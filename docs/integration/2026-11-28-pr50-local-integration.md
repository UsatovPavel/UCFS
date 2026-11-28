# UCFS integration on official main, 2026-11-28

Base: official UCFS main ebb5e166d932d761ab5d774355fab8f0c9e1df80.
PR50: Maxim Rodionov commits c6cd7d7, a5d2eda, 75b515f, cherry-picked with original authors and source trailers.
The fork main before integration is preserved as main-first-try-ai at bd1c1110674ce8c22c4281d766318563c8322341.

The existing fork's publishing/build/DOT support is merged after PR50. The complete previously benchmarked local history (e2214a282208d2057fe69cdc1e8496520e7dbae2) is retained as a merge parent. Its source snapshot had omitted documentation and CI, which are not deletions in this integration. Actual local A/M changes are recorded in the accompanying provenance JSON.

SPPF conflict resolution keeps PR50's sealed Leaf/Binary/Variadic node specialization and reference-identity child membership. It also preserves local packed integer endpoints, mixed hash/equality, canonical interning, full terminal provenance, large-alternative indexing, and optional recognition-only modes. Recognition-only ranges use childless leaves; relational GLL still does not build SPPF and is not expected to benefit from an SPPF-only change.

Kotlin construction syntax RangeSppfNode(input, rsm, type), destructuring and copy remain available through a factory/base helpers. The children property supplies a mutable compatibility view backed by specialized storage, so parser-side access does not materialize retained ArrayLists for binary children. As in upstream PR50, the new hierarchy changes the old JVM constructor/children ABI: dependent JVM artifacts must be recompiled before runtime use.

No runtime speedup is claimed by this source integration. Old benchmark artifacts remain unchanged. Build/test results must be checked before publishing the new main; they are recorded in the local integration evidence and commit notes.

## Validation before publication

Whole-project `test`: 437 tests, zero failures/errors, 5 existing skips. All five PR50 regressions passed. Independent integration review: zero unresolved findings after fixing identity-based indexing above 64 children and making packed-range retention tests inspect superclass fields.

The separate existing `jacocoTestCoverageVerification` fails: aggregated instruction coverage is about21% against95%. The same gate also fails on the saved old main (about51%). Thresholds were preserved. The existing configuration instruments test-shared but does not apply JaCoCo to the solver module's own tests, so this report does not describe all437 functional tests. This CI limitation is recorded, not treated as a successful check; see the accompanying validation JSON. Runtime benchmarks on a newly rebuilt Qilin/CFL-IDR dependency stack remain separate work.
