# Oak Chain composite mount for AEM 6.5 LTS

A read-only, lazily connected view of an Oak Chain validator's segment store, mounted into
AEM's repository at `/oak-chain` through Oak's own `CompositeNodeStore`.

**No Oak bundle is modified.** AEM 6.5 LTS SP3 ships Apache Oak 2.4.0 byte-identical
(sha256 of `oak-segment-tar`, `oak-store-composite`, `oak-store-spi` and `oak-core` match
the Apache release), and this bundle builds against those exact artifacts.

This is Oak Chain's supported path for AEM 6.5 LTS. Operators start from
[AEM 6.5 LTS Integration](https://oakchain.net/guide/aem-integration); this README is the
developer reference behind it.

## How it fits together

```
SlingRepositoryManager ──binds NodeStore──▶ CompositeNodeStore (stock oak-store-composite 2.4.0)
                                              ├─ global  = SegmentNodeStoreFactory (role=composite-global)
                                              │            └─ TarPersistenceService ─▶ the existing repository/segmentstore
                                              │               (opened in place; FileDataStore unchanged)
                                              └─ /oak-chain (read-only) = NodeStoreProvider
                                                   role=composite-mount-oak-chain   ◀── this bundle
                                                   └─ LazyRemoteNodeStore
                                                        └─ ReadOnlyFileStore (Segment Tar 2.4.0, embedded privately)
                                                             └─ HttpPersistence ──GET──▶ validator
                                                                /journal.log /manifest /gc.log /segments/{uuid}
```

## Design rules (each one closes a recorded failure mode)

| Rule | Why |
|---|---|
| Register **only** a `NodeStoreProvider` with a role. Never a `SegmentNodeStorePersistence`, `BlobStore` or `NodeStore`. | `SegmentNodeStoreService` and `SegmentNodeStoreFactory` bind any `SegmentNodeStorePersistence` through an untargeted static-greedy reference, and `SlingRepositoryManager` binds `NodeStore` static-greedy. Publishing either restarts the repository at runtime. In AEM the only `NodeStoreProvider` consumers filter by role. |
| Embed Segment Tar privately (`-conditionalpackage`), including its `spi.*` packages. | Stock Oak exports only `segment.spi*`, but `SegmentArchiveReader.getGraph()` returns `segment.file.tar.SegmentGraph`, which is not exported (OAK-11808). A private copy keeps everything in one class loader. It also means our persistence implements a *private* SPI and cannot accidentally satisfy AEM's references. |
| Embed Oak's commons, cache, toggle and memory packages, its shaded Guava and Caffeine privately too; keep the annotation and App Engine references they carry optional. | The AEM as a Cloud Service SDK's API regions don't let add-on bundles wire to them: `org.apache.jackrabbit.oak.plugins.memory` is in an internal region, the rest in none. Embedded, the bundle resolves on the SDK as on 6.5 LTS. |
| Generate DS/metatype only for `com.oakchain.connector.mount.*`. | The embedded `org.apache.jackrabbit.oak.segment` package contains `@Component` classes. |
| "Lazy" lives inside the `NodeStore`; the provider registers once and stays. | If a mount provider unbinds, `CompositeNodeStoreService` unregisters the composite and the repository goes down. |
| Empty root until the validator answers; a background thread connects and follows the journal head. `getRoot()` never throws. | The composite calls the mount's `getRoot()` on every repository root read. |
| No checkpoints on the mount. | `CompositeNodeStore` checkpoints only the global store and reads read-only mounts at their current root. |
| Journal read newest-first. | Oak's `JournalReader` expects that; the validator serves the file oldest-first. |
| Every mounted node has a primary type (`TypedNodeState`): a missing `jcr:primaryType` reads as `oak:Unstructured`. Diffs between decorated states delegate to the segment store. | Validators before genesis 2.2.0 wrote shard, wallet `content` and organization folders without one, and that history is immutable. From genesis 2.2.0 every container is `oak:Unstructured` and every record `nt:unstructured`, so on a new chain this changes nothing. Oak's JCR layer throws for such nodes, and Sling logged four ERRORs with stack traces per read (about 470,000 log lines in four minutes in the lab). The delegation keeps Oak's record-id fast path for unchanged subtrees. |

## Opt-in flow

The bundle jar is also the opt-in tool. Java is already present wherever AEM runs, so nothing
else needs installing. One offline step and one restart, the same shape as any Oak storage
change:

```bash
JAR=oak-chain-connector.mount-0.1.0-SNAPSHOT.jar
AEM=/opt/aem/author                      # the directory that contains crx-quickstart
export OAKCHAIN_VALIDATOR_TOKEN='<validator token>'   # validators answer 401 without it

# read-only; safe while AEM runs
java -jar $JAR preflight $AEM --validator http://validator:8090 --token-env OAKCHAIN_VALIDATOR_TOKEN
# stop AEM, then (refuses unless AEM is stopped)
java -jar $JAR enable    $AEM --validator http://validator:8090 --token-env OAKCHAIN_VALIDATOR_TOKEN
# start AEM
OAKCHAIN_AEM_AUTH=admin:admin java -jar $JAR verify $AEM --aem-url http://localhost:4502
java -jar $JAR status    $AEM                                     # what is applied; detects drift

# opt out: stop AEM, then
java -jar $JAR disable   $AEM                                     # restores the originals byte for byte
# start AEM; verify with --expect vanilla
```

**preflight** (changes nothing) checks:
- the AEM build;
- that AEM is stopped (the TarMK `repo.lock` is free);
- that storage is TarMK, not MongoMK, standby or a custom segment store;
- that no foreign composite, mount or TAR-persistence configuration exists;
- that `oak-store-composite` and `TarPersistenceService` are installed;
- that every `Import-Package` of this bundle resolves against *this* instance's bundle cache and is allowed by the AEM 6.5 LTS API controller;
- the validator's manifest version, journal head and head segment. An unreachable validator is a warning, because the mount attaches lazily.

**enable** writes nine files (two of them the `SegmentNodeStoreService` override) and touches nothing under `repository/`:

| File (under `crx-quickstart/`) | Purpose |
|---|---|
| `launchpad/config/…/segment/SegmentNodeStoreService.config` | Primary store made inert (`customSegmentStore=true`, target matches nothing). The original is backed up; operator settings are kept. |
| `install/org.apache.jackrabbit.oak.segment.SegmentNodeStoreService.config` | The same override at installer priority 100, so the launchpad (55) original is never re-applied |
| `launchpad/config/…/segment/osgi/TarPersistenceService.config` | Opens the **existing** `repository/segmentstore` in place, `role=oakchain-global-tar` |
| `launchpad/config/…/segment/SegmentNodeStoreFactory%007eoakchain-global.config` | Global store: `role=composite-global`, bound to that persistence. Copies the primary's tuning; `dispatchChanges` and `registerDescriptors` on. |
| `launchpad/config/…/composite/MountInfoProviderService.config` | Read-only mount at the mount path |
| `launchpad/config/…/composite/CompositeNodeStoreService.config` | `enabled=false` (read by Package Manager), `enableChecks=false`. Package Manager's placeholder is backed up. |
| `launchpad/config/com/oakchain/connector/mount/OakChainMountProvider.config` | Validator URL and refresh interval; the optional token goes in a private property in a 0600 file |
| `launchpad/config/com/adobe/granite/maintenance/crx/impl/RevisionCleanupTask%007emain.config` | AEM's Revision Clean Up task, edited in place: `role=composite-global`. Without it the task finds no revision GC and daily maintenance never compacts the repository (see Garbage collection). Only the shipped `~main` instance is edited; none is created. |
| `install/15/oak-chain-connector.mount.jar` | This bundle |

Configs go straight into Felix's persisted store so the first boot cannot race the installer.
Every managed file carries an `oakchain.optin` marker and its SHA-256 is recorded in
`crx-quickstart/oak-chain-opt-in/state.properties`. Replaced files are copied to
`oak-chain-opt-in/backup/`.

- `enable` is idempotent: re-running it with new parameters, or with a newer tool that manages more files, updates in place and keeps the original backups. State is keyed by file path.
- `disable` refuses if a managed file was edited since enable (override with `--force`).
- `verify` checks, for the current boot only:
  - AEM up and all bundles active;
  - the mount bundle active and the mount path served;
  - exactly one composite registration, i.e. no repository restart;
  - the mount connected and no resolution errors;
  - Revision Clean Up's effective `role` is `composite-global` (a code-base config of `RevisionCleanupTask` would override the launchpad one).
  - With `--write-probe` it also checks that a write under the mount is rejected while a global write and delete succeed.

Tokens and credentials never go on the command line: `--token-env VAR` and `--auth-env VAR`
name environment variables instead.

`lab/cycle.sh <vanilla-aem-home> <work-dir> <validator-url> [rounds] [port]` runs the whole
lifecycle repeatedly on a fresh copy:
preflight → enable → start → verify → stop → status → disable → start → verify (opted out) → stop.
`lab/relay.py` is a disposable TCP relay for outage tests; with a log file it records every request line, e.g. which segments AEM fetched.
`lab/validator-gc.mjs` runs validator GC under a live opted-in AEM and judges it (see Garbage collection).
`lab/typed-tree.mjs` writes two records and checks that every node under `/oak-chain` has a NAME primary type on every validator (and through AEM when `AEM` is set).
Both `.mjs` labs expect records where genesis 2.4.0 stores them, `<content>/<collection>/<contentType>-<millis>-<id>`. They read the message from `oak:message` and the bytes from the record's `nt:file` child `file`.
`lab/JmxProbe.java` attaches to a local AEM JVM over the JDK Attach API to read or invoke Oak's GC MBeans.

Validators answer 401 on every route but `/health`, `/health/local` and browser sign-in unless the
`Authorization` header carries the validator token. The labs resolve it the way oak-chain-infra does
(`validatorAuthToken()` / `oak_auth_load`): `OAK_VALIDATOR_AUTH_TOKEN`, else the file
`OAK_VALIDATOR_AUTH_TOKEN_FILE` (default `~/.config/oak-chain/validator-auth-token`). They never print it.
- `cycle.sh` hands it only to the opt-in tool, as `OAKCHAIN_LAB_VALIDATOR_TOKEN`, and passes `--token-env OAKCHAIN_LAB_VALIDATOR_TOKEN` to `preflight` and `enable`, so the mount config carries it too.
- `validator-gc.mjs` and `typed-tree.mjs` send it on every validator call and never to AEM. Before writing they register their test wallet (`POST /v1/register-client`, `clientType=supply-chain`) on every member in `VALIDATORS`, and on any member a leader redirect leads to: registration is member-local. Writes and deletes are EIP-712 envelopes (oak-chain-infra `tx.mjs`) when a member publishes `envelopeDomain` on `/v1/blockchain/config`, as a cluster with `admission.envelope=required` does, and legacy EIP-191 otherwise. The run log names the signing mode.
- `typed-tree.mjs` has no default cluster: `VALIDATORS` is required.
- Both `.mjs` labs refuse members on the live root's ports (8090, 8092, 8094), exiting 2 before any request, unless `--allow-live-root` is given.
- Before `validator-gc.mjs`, enable the AEM under test with `--token-env` so the mount itself can read the validator.

## AEM 6.5 LTS API controller

LTS restricts which bundles may wire to some exports. `com.adobe.granite.apicontroller.FilterResolverHookFactory` maps each restricted exporter to the importer name patterns it accepts.
- `org.apache.jackrabbit.oak-segment-tar` and `com.adobe.granite.dropwizard.metrics` only accept `com.adobe.*`, `com.day.*`, `org.apache.jackrabbit.*` and `org.apache.sling.*`. Any third-party bundle that imports the Segment Tar SPI or `com.codahale.metrics` is refused at resolve time.
- This bundle therefore embeds both privately and imports nothing restricted.
- Renaming the bundle into an allowed namespace would get past the check, but it is the wrong fix.
- `preflight` checks both rules offline against the target instance's own bundle cache.

## Verified on AEM 6.5 LTS SP3 (6.6.3.20260819)

Lab copies of a virgin instance, live 3-validator cluster, validator-0 on `:8090`. Rows are from 2026-11-01 unless they
carry another date.

| Check | Result |
|---|---|
| Boot on composite | `CompositeNodeStoreService` mounts `oak-chain` and registers the composite; the repository and all 591 bundles come up; 0 ERRORs in the final run |
| `/oak-chain` via Sling/JCR | Genesis tree readable (`/oak-chain/00/00/00/0x000…/content/genesis`) |
| External binary | `…/genesis/do-it-live.jpeg` served by AEM; its SHA-256 equals the content hash in its Oak blob id |
| Write under the mount | Rejected by Oak's `ReadOnlyBuilder` (stock composite); writes to `/content` succeed |
| Boot with validator down | Repository up immediately; `/oak-chain` 404 |
| Validator comes up | `/oak-chain` appears within one refresh; still one composite registration, one repository start |
| Validator outage after connect | Cached nodes stay readable; binaries and uncached segments fail; global reads and writes unaffected; recovers without a restart |
| Updating this bundle | Repository bounces once by design (provider unbind); AEM recovers; logs typical repository-restart noise |
| Validator GC under the mount (`lab/validator-gc.mjs`, isolated 3-validator cluster on trunk `d6962279` with the GC test profile, AEM mounting validator-0 through the logging relay) | 16/16 assertions pass. 22 writes (2.9 MB of messages, 4 binaries) read through AEM, 19 deleted and gone from AEM within 4 s; validator-0 ran 2 full and 2 tail compactions, reclaimed 3.16 MB and shrank from 3.1 MB to 0.19 MB; binary GC released the 3 deleted binaries; all 18 pre-GC segments left the TAR files, AEM had fetched each of them, and each answers 404. Throughout, 639 control reads through AEM (message content and binary bytes) were all correct (max 23 ms); a write after GC appeared in AEM; 0 SegmentNotFound, 0 commit failures, 0 async-index warnings, 0 ERROR lines. |
| AEM Revision Clean Up after opt-in | Before the fix, the role-less status reads "no service of type RevisionGCMBean found". With `role=composite-global` the real task ran from Operations: estimation measured the in-place `repository/segmentstore` and skipped (+1%, below 1 GB, as AEM does). Forced once (estimation off over JMX), it ran a full compaction and cleanup of that store with the mount attached; the task SUCCEEDED, `gc.log` gained its entry, and verify stayed clean. |
| Upgrading the tool on an opted-in instance | Re-running `enable` with the version that also manages `RevisionCleanupTask~main` backed up the shipped original first; `status` showed no drift. |
| Opt-in lifecycle, 2 rounds (`lab/cycle.sh` on a fresh copy of a virgin instance) | 16/16 steps pass. Opted in: 591/591 bundles active, one composite registration, mount connected, 0 ERROR lines, mount write rejected, global write OK. Opted out: 590/590 active, bundle uninstalled, `/oak-chain` 404, primary TarMK back on `repository/segmentstore`, 0 ERROR lines. enable ≈1 s, start+verify ≈11 s |
| Live cluster round trip, 2026-12-18 (`lab/typed-tree.mjs --allow-live-root` with `AEM` set) | 10/10 assertions pass:<br>• Two EIP-712-signed records committed.<br>• All three validators agree on 108 nodes, every one typed NAME.<br>• AEM reads all 108 with the same types, and its `error.log` gains no ERROR line.<br><br>Each head advance reaches AEM within one 5 s refresh. |
| Current bundle (Oak commons, cache and shaded Guava embedded), 2026-12-18 | `lab/cycle.sh`, 2 rounds: 16/16 steps pass, 0 ERROR lines in four boots; with the mount enabled, 592/592 bundles active.<br><br>Reading all of `/oak-chain` through AEM matches the validators' 108 nodes and primary types, and the genesis binary's SHA-256 equals its blob ID. |
| Genesis 2.4.0 record layout, live cluster, 2026-12-19 (fresh copy on `:4503` mounting validator-0 through `lab/relay.py`) | `lab/typed-tree.mjs --allow-live-root` on trunk `95c88f6f87`: 10/10 pass. Two EIP-712 records stored at `content/page/page-<millis>-<id>`, one under an organization. All three validators agree on 134 nodes, every one typed NAME. AEM reads all 134 with the same types and logs no ERROR line.<br><br>`lab/validator-gc.mjs --allow-live-root` after the cluster was relaunched on trunk `2b51f64db7` with the GC test profile: 16/16 pass in 214 s.<br>• 22 writes at their collection paths, read through AEM by `oak:message` and by bytes from `file`; 19 deletes gone from AEM within 4 s.<br>• validator-0 ran 2 full and 2 tail compactions, reclaimed 3.15 MB and shrank from 3.1 MB to 0.19 MB; binary GC covered the 3 deleted binaries (1 deleted there, 2 already gone from the members' shared blob directory).<br>• All 15 pre-GC segments left the TAR files; AEM had fetched each of them, and each answers 404.<br>• 621 control reads through AEM all correct (max 93 ms); a write after GC appeared in AEM; 0 SegmentNotFound, commit failures, async-index warnings or ERROR lines. |

Unit tests (`mvn test`) reproduce the Oak layer in-process: Apache Oak 2.4.0 `FileStore` served over the validator HTTP contract and mounted in a stock `CompositeNodeStore`.

## Garbage collection

**On the validators.** Segment GC and binary GC run in every validator by default. The mount follows the
validator's journal, so it moves to the compacted head on its next refresh. A reader pinned to an older
revision (a JCR session that never refreshes, a backed-up observation queue) is safe for one full GC
cycle, because validators retain two generations. After that its uncached segments can be gone: the
validator answers 404 for a segment it no longer holds, even while one is still in its cache. When that
happens is not fixed: Oak rewrites a TAR file only when that saves at least 25% (`TarReader.sweep`), so
deleted content can survive many cycles. A binary that binary GC released answers 404 on `/api/blob`.
`LazyRemoteNodeStoreTest.validatorRevisionGcUnderTheMount` pins this down on Oak 2.4.0.

**In AEM.** AEM's Revision Clean Up task asks Oak's `RepositoryManager` for the revision GC with no role,
and Oak turns that into the OSGi filter `(!(role=*))`. After opt-in the only revision GC is the global
store's (`role=composite-global`), so the role-less lookup answers "no service of type RevisionGCMBean
found" and daily maintenance would never compact the repository. `enable` therefore sets the task's own
`role` property, and `verify` checks the effective value. Data Store GC needs nothing: its lookup has no
role filter and finds the global store's blob GC.

## Repository restart triggers (static-greedy references in AEM 6.5 LTS)

| Trigger | Rebinds | Mitigation |
|---|---|---|
| A new `SegmentNodeStorePersistence` service | `SegmentNodeStoreService`, `SegmentNodeStoreFactory` | Never publish one. `enable` targets both references by role, so an unrelated persistence service cannot match. |
| A new, higher-ranked `NodeStore` | `SlingRepositoryManager` | Never publish one. The composite is the only NodeStore. |
| A new unfiltered `BlobStore` | the global store | Never publish one. The mount's `HttpBlobStore` is private. |
| Mount provider unbind (bundle update/stop, config change) | `CompositeNodeStoreService` unregisters the composite | Treat like an Oak bundle: change it in a maintenance window |
| `MountInfoProviderService` config change | the composite (static) | Same |

## AEM as a Cloud Service SDK (not supported)

Tried on the AEM as a Cloud Service SDK 2026.10 (Apache Oak 2.8.0), 2026-12-18.

- **The bundle runs there.** It resolves because of the embedding rule above. On a booted copy, after `enable` and
  a restart, `verify` passes:
  - The bundle is active, and `/oak-chain` is mounted and connected.
  - There is one composite registration.
- **Writes under the mount are rejected there too.**
- **The SDK's indexes don't survive it.** Once any non-default mount exists, Oak treats a versioned Lucene index
  (`name-N`) as active only if it carries `:oak:mount-*` index data (`LucenePropertyIndex.filterReplacedIndexes()`,
  `IndexName.isIndexActive`). The SDK's versioned indexes have none, so most of them go unused and many queries
  traverse, Sling's alias and vanity-path queries among them.
- **AEM 6.5 LTS is unaffected:** its indexes are unversioned.
- **No counterpart in the cloud.** In AEM as a Cloud Service, Adobe manages the repository configuration, so `enable`
  has no counterpart there.

## Known limits

- Chain changes reach JCR observation late and in batches: the composite dispatches only on AEM's own commits, so a chain change appears in the diff of the next one. Listeners and workflow launchers that match `/oak-chain` will see it. For timely chain events use the validator's event stream.
- No query indexing of mount content.
- Readers that hold one revision across two validator GC cycles can lose uncached segments (see Garbage collection).
- A reader is pinned to one validator (logical, not physical, convergence).
- Unsupported topology for AEM 6.5 LTS on TarMK.
