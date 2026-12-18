# Nine-key asset checks and regeneration

The normal host and CI gate runs `node tools/check-ninekey-assets.mjs --check`.
It checks the asset descriptor, table format, packed assets and curated-word
coverage. This is an integrity and coverage check, not proof that the tables
match a fresh build from the original corpora. It reports existing warnings
separately from failures.

`tools/lexicon/check-t9-index.mjs` and `tools/lexicon/gen-t9-index.mjs` are
historical. The former uses the table under test as its own input and cannot
detect arbitrary removals or reordering. Its 24-word limit predates current
tables. The latter can overwrite the asset without preserving its v2 header.
Do not use either to regenerate or certify current tables.

For an actual regeneration comparison, supply all exact, provenance-verified
inputs to `tools/gen_t9_index.py --check --out-index <existing-index> --out-full
<existing-full>`. This read-only mode rejects missing sources instead of
reporting success. The current tables also contain intentional curated and
ranking changes, so assess any reported differences before considering a write.
Never substitute a similarly named corpus solely because its filename matches.

## Local source inventory, 2026-12-06

These are observations in the local workspace, not pinned provenance for a
future build. The first four paths are relative to the `work` directory that
contains the checkout; the last path is relative to the checkout.

| Input | Observed SHA-256 |
| --- | --- |
| `work/t9-corpus6.txt` | `48d5f38c856a7d0a035787fa854b3f8f7a21305dafd6368b24b07fd39d40ccdc` |
| `lexicon-t7/out/sogou-v3/source/sogou-cn.txt` | `6def8e189c7f0a660b2504b7c3c5b6f10f530326239a756342d0759c64531657` |
| `lexicon-t7/out/sogou-v3-ext/sogou-extended.txt` | Missing; exact input and provenance unavailable |
| `dictionary-private-source-20261023/sogou-import-test/official-hotwords.txt` | `a4b7a84cf7d978e1cbcd2ae9900bc42f4c3d42d7284abd7f0dd9a72ee3b2199e` |
| `tools/t9_curated.tsv` | `86d27b81e71127e312ea90dd8ee38116534c00f400e8100538ab90758f59ab9c` |

The historical `tools/t9_manifest.json` describes older inputs and output hashes;
it is not a provenance manifest for the current tables. No regeneration claim
can be made from the available inventory alone.

`tools/check-ninekey-all.mjs` uses the same workspace root as the generator.
It can run independent checks when inputs are missing, but reports
`INCOMPLETE` and exits 2 if any step is skipped. `--list` only describes the
plan; its exit status does not claim that the checks passed.
