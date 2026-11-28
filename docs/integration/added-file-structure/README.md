# Structure of the additions integrated at 04fdb97

The review applies the limit of nine immediate source files/subpackages to the
119 added files in `04fdb976ca8667b6b4b686a5c9e06563a6f9e7c6` relative to its
first parent. Small cohesive packages are not padded to five entries.

The compatibility-preserving refactor leaves one unresolved namespace-root
count: `org.ucfs` has ten children (previously eleven). All affected production
and test modules below that namespace have at most nine. Moving the public
`org.ucfs.relation` package under `input` would reach nine at the namespace
root, but would change public JVM names used by external adapters. That move
is deliberately left for an explicit compatibility decision; the audit reports
this remaining violation rather than hiding it.

The public parser entrypoints remain in `org.ucfs.parser`. Their implementation
is grouped by responsibility:

| Package | Responsibility |
| --- | --- |
| `parser.component` | Position SCC order, retirement epochs and prefix memoization |
| `parser.recognition` | Completion histories, replay caches and return delivery |
| `parser.relation` | Relational descriptor deltas and continuation cache |
| `descriptors` | Worklist keys, component queue and structural interning |

Small input capability contracts share files with their related base contracts:
`IInputGraph.kt` contains ordinary graph capabilities, `FiniteDomainInput.kt`
contains finite-domain capabilities, `ILabel.kt` contains label types and
`Edge.kt` contains edge value types. Parser exception types share `IGll.kt`;
relational statistics share `RelationalGll.kt`. Their public class names remain
unchanged by these consolidations.

Tests now use actual thematic subpackages under `parser`: `component`,
`recognition`, `completion`, `replay`, `input`, `continuation`, `storage`,
`probes` and `relation`. Storage tests distinguish descriptor keys, handled
membership, SPPF and interning; relational tests distinguish values,
continuations, descriptor deltas, contracts and returns. All test class simple
names and bodies are retained. Selectors using old test fully qualified names
must follow the mappings in [relocations.json](relocations.json), including
`parser.ReachNoInternHeapProbeTest` → `parser.probes.ReachNoInternHeapProbeTest`.

The historical integration provenance and validation JSON files describe the
original commit and remain unchanged. The relocation map records current source
locations without rewriting that historical evidence.

Run the source-only audit from the repository root:

```sh
python3 docs/integration/added-file-structure/check_structure.py .
```

The audit checks every original Kotlin body, all added-file destinations,
declaration/test-annotation counts, affected package fanout, path/package
alignment and stale moved-symbol references. It writes `static-validation.json`
beside itself. This audit does not compile Kotlin or execute tests; full solver
compilation and tests remain required before integration.
