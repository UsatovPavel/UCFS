# Relation package migration

The structural rule is strict: no affected package, including the `org.ucfs`
namespace root, may exceed nine immediate files/subpackages. The root had eleven
entries after the integration at `04fdb97`. Moving the internal interner into
`descriptors` removes one; nesting finite-domain relation values under `input`
removes the other. Edge shapes share the graph contract file so `input` also
stays at nine. No namespace-root exception or old-package aliases are retained.

| Previous name | New name | Visibility |
| --- | --- | --- |
| `org.ucfs.relation.FiniteRelation` | `org.ucfs.input.relation.FiniteRelation` | Public |
| `org.ucfs.relation.RelationValuePoolStats` | `org.ucfs.input.relation.RelationValuePoolStats` | Public |
| `org.ucfs.relation.FiniteRelationValuePool` | `org.ucfs.input.relation.FiniteRelationValuePool` | Internal |

This changes public Kotlin/Java source names and JVM class descriptors. Consumers
must update imports/fully qualified references and recompile against the new
solver. Existing compiled callers using the old classes are incompatible with
the relocated classes. Relation algorithms, data representation, class names,
function bodies and member signatures within each class are unchanged; public
parser and input contract names are unchanged. Relational parser/input method
signatures now refer to the relocated value classes.

A source-only read of the current Qilin and CFL-IDR consumers found seven old
`FiniteRelation` imports and no other old-package references in their searched
source trees:

- Qilin production: `qilin.ucfs/.../idr/RelationalIdrQueries.kt` and
  `RelationalTypedIdrInput.kt`.
- Qilin tests: `RelationalIdrQueriesTest.kt`, `RelationalTypedTerminalSetTest.kt`
  and `RelationalTypedTerminalIndexTest.kt`.
- CFL-IDR production: `src/main/kotlin/org/cfl_idr_with_gll/RelationalIntersectionApproximation.kt`.
- CFL-IDR tests: `src/test/kotlin/correctness/RelationalIntersectionTest.kt`.

Their import-only patch is staged separately in the diploma workspace at
`docs/ai/pr50-main-integration/added-file-structure/consumer-relation-package.patch`.
It was checked using `git apply --check` with `qilin.ucfs/**` selected in Qilin
and `src/**` selected in CFL-IDR. Neither consumer worktree was modified. The
consumer manifest records current commits, preexisting dirty state and original
source hashes. Apply/rebuild consumers only after the frozen `04fdb97` benchmark
finishes; do not replace its dependency jar during a run.

Kotlin compilation, solver tests and consumer compilation/tests remain required.
The source-only audit establishes structure and source conservation, not runtime
validation or binary compatibility with previously compiled consumers.
