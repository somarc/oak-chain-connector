# Genesis console for AEM 6.5 LTS

**Tools > Oak Chain > Genesis** explains the Oak Chain genesis by reading the genesis node the mount serves
at `/oak-chain/00/00/00/0x0000000000000000000000000000000000000000/content/genesis`. It reads with the
user's own session and writes nothing. Genesis carries no resource types on purpose: the console maps it.

```bash
mvn install    # from the repository root; builds console/ and this package
# Package Manager, or:
curl -u admin:admin -F file=@ui.apps/target/oak-chain-connector.ui.apps-0.1.0-SNAPSHOT.zip \
  -F force=true -F install=true http://localhost:4502/crx/packmgr/service.jsp
```

Then open `/apps/oak-chain-connector/content/genesis.html`. A suffix renders another genesis-shaped node,
for example `genesis.html/content/oak-chain-fixtures/genesis-2.3.0`. Users need read access to
`/apps/oak-chain-connector` and to the genesis node.

## What it shows

| Part | From genesis |
|---|---|
| Motto and image | `message`, and the first image `nt:file` among the sections (`do-it-live.jpeg`) |
| Introduction | `jcr:title`, `jcr:description`, `tagline`, `ethos`, `northStar` |
| Seal | `version`, `networkName` (`chainId` before 2.4.0), `integrityDigest`, `genesisValidator`, `genesisDate` |
| Genesis node properties | every other property of the genesis node, collapsed |
| Sections | in the order of `sections`, each with `jcr:title` (else its name), `jcr:description` and its values |

- Child order is not stored, so nested nodes and properties read in natural name order (`step-2` before `step-10`).
- Numbered keys (`step-1`, `item-1`, `bet-1`, `oath-1`, …) render as numbered lists.
- Values that read `METHOD /path: purpose` render as a route table.
- A shape's `fields` node renders as a table (required fields first), and its `example` as a record table.
- A name in `sections` without a node is marked missing. A node that `sections` leaves out is shown last and marked unlisted.
- Genesis before 2.4.0 has no `sections`: its children appear in name order, and the page says so.
- Nesting deeper than 8 levels or more than 500 nodes is cut, with a note.

## States

| State | When | Shown |
|---|---|---|
| ready | genesis is readable | the page above |
| mount-absent | `/oak-chain` is not served: the mount is not enabled, or its validator has not answered yet | warning; reload once the validator answers |
| genesis-missing | the mount is served but the node is not there, or the user cannot read it | warning naming the path |
| unreadable | reading failed, for example on an uncached segment while the validator is down | error with the cause; logged as WARN |

## Layout

| Path | Purpose |
|---|---|
| `/apps/cq/core/content/nav/tools/oak-chain` | Tools group *Oak Chain* (`id=oak-chain-tools`) with the *Genesis* item (`id=oak-chain-genesis`, icon `book`) |
| `/apps/oak-chain-connector/content/genesis` | `granite/ui/components/shell/page`, `consoleId=oak-chain-genesis`; `content` carries `genesisPath` and `mountPath` |
| `/apps/oak-chain-connector/components/genesis` | HTL; `data-sly-use` of `com.oakchain.connector.console.GenesisConsole` |
| `/apps/oak-chain-connector/clientlibs/genesis-console` | CSS, category `oak-chain-connector.genesis-console`, proxied |
| `/apps/oak-chain-connector/install` | `com.oakchain.connector.console`: the Sling Model. Its package is exported because HTL compiles `data-sly-use` classes against AEM's dynamic class loader. |

The console bundle is separate from the mount bundle: updating the mount bundle restarts the repository
(see [`mount/README.md`](../mount/README.md)), updating this one does not.

## Lab

`lab/console-lab.py <aem-url> <package.zip> <fixtures-dir> --error-log <error.log>` installs the package on a
lab instance and imports two real genesis fixtures under `/content/oak-chain-fixtures` (`<fixtures-dir>` holds
`genesis-2.4.0.json`, `genesis-2.3.0.json` and the genesis image `do-it-live.jpeg`). It then asserts what the
console renders: the Tools entry, each state, 2.4.0 in `sections` order with its seal and image, the 2.3.0
fallback, and no new ERROR lines. When the mount serves a genesis that lists its sections, the console's default
page gets the same 2.4.0 checks against that genesis, read through AEM. It refuses `:4502` unless `--allow-4502`
is given.

`lab/GenesisFixture.java` writes the fixtures with the validator's own `CanonicalGenesisContent` on an
in-memory store, verifies them as a validator does, and leaves out the image, which the lab uploads:

```bash
OAK=~/.m2/repository/org/apache/jackrabbit/oak-segment-consensus/<version>/oak-segment-consensus-<version>-standalone.jar
java -cp "$OAK" ui.apps/lab/GenesisFixture.java fixtures/genesis-2.3.0.json 1797537600000
# another genesis version: compile its CanonicalGenesisContent (and RecordContract) first and put the classes ahead of $OAK
```

### Verified on AEM 6.5 LTS SP3 (6.6.3.20260819), 2026-12-18

A fresh copy of a virgin instance, mount enabled and pointed at an unreachable validator: the live cluster
was running a GC campaign and was not mounted. Fixtures: genesis 2.4.0 from
[somarc/jackrabbit-oak#52](https://github.com/somarc/jackrabbit-oak/pull/52) at `c3d6ad2fa9` and genesis
2.3.0 from trunk (`oak-segment-consensus` 2.9.0-somarc-SNAPSHOT).

| Check | Result |
|---|---|
| `lab/console-lab.py`, first install (`cc8df8b`) | 23/23 assertions pass: Tools entry with the stock groups kept; mount-absent alert while `/oak-chain` is 404; 2.4.0 with its 17 sections in `sections` order, table of contents, titles, seal and image (bytes match `ed06f9cb…`); 2.3.0 in name order, names standing in for its six untitled sections, the name-order note; missing-genesis alert; 0 new ERROR lines |
| Same instance, package upgraded to `1a14915`, then `9c0cf02` | 23/23 each time; 0 ERROR lines in `error.log` since boot, all 592 bundles active |
| Rendered through the mount | Not in this run; see the next section. |

### Rendered through a live mount, 2026-12-19

A fresh copy of the same virgin instance on `:4503`, mount enabled against the live three-validator cluster
(jackrabbit-oak trunk `95c88f6f87`, genesis 2.4.0, `integrityDigest` `5d149648…ce4e`), validator-0 on `:8090`
read through `mount/lab/relay.py`.

| Check | Result |
|---|---|
| `lab/console-lab.py` | 31/31 assertions pass. The console's default page renders the mounted genesis: motto, its 17 sections in `sections` order, table of contents, titles (the image section, untitled, under its node name), seal and image (bytes match `ed06f9cb…`, served from the validator's `/api/blob`). The fixture checks pass as before. 0 new ERROR lines. The one ERROR line since boot came before the run: Felix metatype rejecting a stock Adobe DAM bundle's metatype XML when the mount tool's `verify` read `/system/console/status-Configurations.txt`. |
| Browser | Full page rendered in the Granite shell: 17 sections, 18 tables. |
| After the cluster's relaunch on trunk `2b51f64db7` (`integrityDigest` `f1b8af27…5a2e`) | `lab/console-lab.py` 31/31 again, the seal showing the new digest; 0 new ERROR lines |
