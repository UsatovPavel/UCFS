# Component reachability and incremental return delivery

`org.ucfs.parser.ComponentGll.forEachPair(start, input, targets, sources, sink)`
is a one-shot endpoint query over a static graph and RSM. Its GLL context belongs
to that call. The sink receives the raw selected pairs; the consumer owns their
persistence. A callback failure aborts the call rather than returning a completed
summary. Callbacks may start independent queries.

`Summary.mode` identifies the path actually taken:

- `component-epochs`: a complete finite consumed-edge topology is available.
  Positions are processed in SCC order. A component retires only after its
  descriptors and deferred returns reach a local fixed point. GSS caller and
  terminal-matcher registrations persist for later components.
- `streaming-ordinary`: topology is uncertified; ordinary worklist histories
  remain live.
- `legacy-fallback`: unsupported RSM control identities use the existing batch
  path, which may retain result ranges. `retainedRootRanges` reports this cost.

The graph, labels, equality/hash behavior and RSM must remain stable throughout
the query. Custom graph subclasses must explicitly certify hidden edges before
component retirement can be used. Existing `Gll.parse` remains the full-SPPF API.

## Return cursors

Set `ucfs.gll.return-terminal-step=true`, `ucfs.gll.grouped-returns=true` and
`ucfs.gll.return-log-cursors=true` before the query to enable cursor delivery in
certified component mode. The cursor flag defaults to false. The last flag alone
does not switch non-epoch or borrowed-history contexts to cursor ownership.

Each callee retains one deduplicated endpoint set and an append log. Every return
group records its consumed prefix. Fresh endpoints schedule groups without
copying an endpoint set for every waiting group. Registering another terminal
replays all current endpoints through the group's matcher. Targets are still
united within each flush before ordinary GLL successor descriptors are scheduled.

A group acknowledges only the snapshot whose collection and sends completed.
Later events remain queued. Epoch retirement replaces the endpoint set/log and
advances its generation; existing groups reset obsolete cursors lazily. The
stored endpoint objects are replayed directly, including null and equal aliases.
Collection mutation fails fast; recursive cursor flush and retirement during
active delivery or membership updates are rejected. A failed internal delivery
may replay already sent targets on retry; normal descriptor membership removes
those repeated obligations.

`Summary.deferredReturnsEnabled` reports whether a deferred-return manager exists.
With `ucfs.gll.progress=true`, the `#UCFS-GLL-position-scc` record reports the
installed policy as `return_cursors_enabled=true|false`. This is read after
epoch installation; the public Summary constructor and copy ABI stay unchanged.
Retention logs additionally expose `return_cursor_mode` and
`return_cursor_log_entries`. A requested flag does not imply that an uncertified
or legacy fallback used it.

This representation removes per-group endpoint copies. Large input SCCs, required
GLL facts, future work and consumer result storage still determine total memory.
Whole-program time and memory must be measured separately from finite controls.
