# Lab 2: Primary–Backup Service
## Preface
### Goals
* Provide a fault-tolerant, linearizable key/value service using primary/backup replication.
* Ensure only one primary can process client requests at any time (avoid split brain). 
* Keep backup state identical to the primary.
* Achieve exactly-once semantics for client operations by wrapping the application in AMOApplication. 

### Desired fault model
* Nodes (servers/clients) may crash and do not restart.
* The network may drop, delay, reorder, or duplicate any message.

### Challenges
* Preventing split brain and stale reads when views change and messages can be delayed or re-ordered.
* Performing atomic state transfer when a new backup appears

### Assumptions
* Clients and servers obey the protocol.
* Clients keep at most one outstanding request.
* The ViewServer is available (it does not crash).

## Protocol
### Kinds of node
* PBClient: sends key/value operations to the primary.
* PBServer: can act as primary, backup, or idle.
* ViewServer:  assigns primary/backup roles and manages views.
### State at each kind of node
* PBClient
  * seqNum: integer. Meaning: this client’s RPC sequence (at-most-once).
  
Init: 1. Constraint: strictly increasing by 1 per new request.
cachedView: tuple {viewNum: int, primary: addr, backup: addr}.
Init: null (unknown). Constraint: replaced wholesale when refreshed from VS.
pendingReq: optional record {seqNum, op} of the in-flight request.
Init: null. Evolves: set on send; cleared on successful reply.
lastResult: optional {seqNum, result} to match replies to the current request.
Init: null. Evolves: overwritten when a matching reply arrives; ignored if seq mismatch.
The client never pipelines; timers re-send if needed. 
l04-lab-2-ta
PBServer (common to all roles)
role: enum {primary, backup, idle}.
Init: idle. Evolves: set according to latest acknowledged view.
currentView: {viewNum, primary, backup}.
Init: {STARTUP_VIEWNUM, null, null} as observed via VS replies. Constraint: must only move to a new view after seeing VS’s reply for that view; ignore older views. 
How to write and the template
app: AMOApplication (the wrapped KV application with at-most-once).
Init: empty app & empty AMO history. Constraint: only mutated by applying operations via the protocol; duplicates are ignored by AMO. 
l2-rpc
inflightOp (primary only): optional {opId, op, clientSeq} marking the single operation currently being replicated.
Init: null. Constraint: at most one at a time (lab explicitly recommends single-request processing). 
l04-lab-2-ta
stateTransferring (primary only): boolean flag that a new backup is syncing.
Init: false. Constraint: while true, primary does not process client ops; clients will retry. 
l3-pb-2
Auxiliary types used above:
addr = server identifier/address; opId = unique per forwarded op (e.g., pair {clientId, seqNum}); op = {type ∈ {Get, Put, Append}, key, value?}.
Messages
All messages include the sender’s view number. Receivers drop messages whose viewNum ≠ their currentView.viewNum (prevents stale or cross-view traffic). 
l04-lab-2-ta
List of message kinds:
Ping(viewNum)
ViewReply(view)
GetView
ClientRequest(seqNum, op, viewNum)
ClientReply(seqNum, result)
Forward(opId, op, viewNum)
ForwardAck(opId, viewNum)
StateTransfer(viewNum, snapshot)
StateTransferAck(viewNum)
ErrWrongPrimary(viewNum?)
ErrWrongView(expectedViewNum)
For each kind of message:
1) Ping(viewNum)
Source: PBServer (any role).
Destination: ViewServer.
Contents: viewNum (server’s believed view).
When: periodically on PingTimer; also on startup with STARTUP_VIEWNUM.
Spontaneous?: Yes (timer-driven).
At destination: VS marks the server alive, records the server’s last known view; may return the current view in ViewReply. VS only advances views after the current primary has acknowledged the current view via a Ping. 
How to write and the template
 
How to write and the template
2) ViewReply(view)
Source: ViewServer.
Destination: PBServer (the pinging server).
Contents: {viewNum, primary, backup}.
When: in direct response to Ping.
At destination: server updates currentView; if it becomes primary with a new backup, set stateTransferring = true and initiate StateTransfer before accepting clients. If it becomes non-primary, it rejects client requests. 
l3-pb-2
3) GetView
Source: PBClient.
Destination: ViewServer.
Contents: none.
When: on cold start, after ErrWrongPrimary/ErrWrongView, or client timer expiry.
Spontaneous?: Yes (client-side).
At destination: VS replies with current view (out-of-band; modeled as RPC return). Client sets cachedView to the returned view. (Clients do not query VS per operation.) 
section-01
4) ClientRequest(seqNum, op, viewNum)
Source: PBClient.
Destination: PBServer (role: primary per cachedView).
Contents: client seqNum, operation op, and viewNum the client believes.
When: whenever app issues a command and pendingReq is null.
Spontaneous?: Yes (client-side send).
At destination:
If server is not primary or viewNum mismatches, reply ErrWrongPrimary or ErrWrongView.
If stateTransferring == true or inflightOp != null, drop (client will retry). 
l04-lab-2-ta
Else set inflightOp, send Forward. Set ForwardRetryTimer. No local app execution yet. 
section-01
5) ClientReply(seqNum, result)
Source: PBServer (role: primary).
Destination: PBClient.
Contents: seqNum, result from app.
When: after receiving matching ForwardAck and applying op locally.
At destination: client accepts only if seqNum == pendingReq.seqNum; sets lastResult, clears pendingReq, cancels client timer.
6) Forward(opId, op, viewNum)
Source: PBServer (role: primary).
Destination: PBServer (role: backup).
Contents: unique opId (e.g., {clientId, seqNum}), op, viewNum.
When: on accepting a client request (see 4).
Spontaneous?: Yes (caused by client request).
At destination: if viewNum ≠ currentView.viewNum, ignore; else execute op via AMOApplication (dedup by opId), then send ForwardAck. 
l04-lab-2-ta
7) ForwardAck(opId, viewNum)
Source: PBServer (role: backup).
Destination: PBServer (role: primary).
Contents: opId, viewNum.
When: immediately after applying the forwarded op.
At destination: if matches current inflightOp, clear inflightOp, apply the same op locally on AMOApplication, send ClientReply, and cancel ForwardRetryTimer. Otherwise ignore.
8) StateTransfer(viewNum, snapshot)
Source: PBServer (role: primary).
Destination: PBServer (role: backup that is new in this view).
Contents: viewNum, a full snapshot of the AMOApplication (app data + AMO history).
When: upon learning from ViewReply that the view has a new backup.
Spontaneous?: Yes (triggered by view change).
At destination: if viewNum matches and this node is the designated backup, overwrite its app state once per view (late/duplicate snapshots are ignored after first apply), reply StateTransferAck. 
l3-pb-2
 
l04-lab-2-ta
9) StateTransferAck(viewNum)
Source: PBServer (role: backup).
Destination: PBServer (role: primary).
Contents: viewNum.
When: after applying the snapshot.
At destination: set stateTransferring = false; primary may accept client requests again; cancel StateTransferTimer.
10) ErrWrongPrimary(viewNum?)
Source: PBServer (non-primary).
Destination: PBClient.
Contents: optionally the server’s currentView.viewNum.
When: on receiving a ClientRequest while not primary.
At destination: client triggers GetView and retries.
11) ErrWrongView(expectedViewNum)
Source: PBServer (any role).
Destination: PBClient.
Contents: expectedViewNum.
When: received ClientRequest with stale/unknown view.
At destination: client refreshes view from VS and retries.
Timers
List of timers:
PingTimer (tick pattern)
ClientTimer (discard pattern)
ForwardRetryTimer (discard pattern)
StateTransferTimer (discard pattern)
For each timer:
1) PingTimer
Set by: PBServer (any role).
Contents: none.
When set: once at startup; reset every time it fires.
On fire: send Ping(currentView.viewNum) to VS. Expect ViewReply(view); update currentView, possibly trigger StateTransfer.
Ignore conditions: never (tick).
Reset?: yes (tick).
Other timers/messages: none beyond the above.
2) ClientTimer
Set by: PBClient.
Contents: seqNum of the current pendingReq.
When set: whenever client sends a new ClientRequest.
On fire: if the timer’s seqNum ≠ pendingReq.seqNum, ignore; else retry the ClientRequest to the cached primary. After N consecutive failures or an immediate ErrWrong*, issue GetView, update cachedView, resend.
Reset?: set again after each resend until reply arrives.
3) ForwardRetryTimer
Set by: PBServer (primary).
Contents: opId of inflightOp.
When set: after sending Forward.
On fire: if inflightOp still matches opId, resend Forward; else ignore.
Reset?: yes, while the same inflightOp is outstanding.
4) StateTransferTimer
Set by: PBServer (primary).
Contents: viewNum of the transfer.
When set: after sending StateTransfer.
On fire: if stateTransferring==true and currentView.viewNum unchanged, resend StateTransfer; else ignore.
Reset?: yes, until StateTransferAck is received.
Correctness/Liveness Analysis
We lean on the six rules (slides) for safety, and on retry + VS progress for liveness. 
section-01
Per-message resilience (delay/reorder/drop/dup)
ClientRequest: If delayed or lost, client timer resends. Non-primary or wrong-view replies drive a GetView refresh. No double-execution because the server uses AMO and the primary won’t apply until it gets ForwardAck. 
section-01
 
l2-rpc
Forward: May be duplicated or reordered; backup checks view and dedups by opId in AMO before executing, then acks. Primary retries on timeout. 
l04-lab-2-ta
ForwardAck: If lost, primary resends Forward. If duplicated/late, it only matches the current inflightOp; otherwise ignored.
StateTransfer/Ack: Retries on timeout; backup overwrites once per view and ignores late duplicates; primary resumes service only after Ack. 
l04-lab-2-ta
Ping/ViewReply: Reordering harmless—servers adopt only the latest view number; VS advances only after primary ack of the current view, preventing it from racing ahead. 
How to write and the template
Groups of lost/delayed messages
Long sequences of drops are treated as extreme delays: every sender with a timer keeps retrying (client, primary’s forward, state transfer). Because non-primary refuses clients, we never “go wrong”—we just delay until a correct route/view is discovered. 
l04-lab-2-ta
If both a reply and its retransmission are dropped repeatedly, timers continue; eventually either a fresh view is fetched or the same request succeeds on the current primary.
Node crashes / disappearances and later return
Client crash: no effect on safety; on restart it can resume with a fresh seqNum space (client identity determines AMO keys).
Backup crash: VS can form a view with {primary, null} and later add an idle server as the new backup; primary performs state transfer before resuming normal ops with a backup. 
How to write and the template
Primary crash: VS promotes the old backup (rule 3); clients refresh view and talk to the new primary. Because primary waits for ForwardAck before replying, we avoid “write visible only at old primary”. 
section-01
Reappearing old primary: it is on an old view; it must not respond to clients (rule 4) and its forwarded ops will be rejected by view check at the current primary/backup. 
section-01
Partitions and resolution
If the old primary is partitioned from VS but reachable by some clients, it will still forward to its known backup; the up-to-date node (new primary) rejects the message by view, so the client observes an error and performs GetView. This prevents two responding primaries (rule set 1/2/4/5). 
l2-rpc
When the partition heals, periodic Ping aligns roles/views; no state corruption because of view-number guards and AMO dedup.
Known liveness hole (by design of VS): if a primary fails before acknowledging its view, VS may not progress (cannot form a new view safely). This limitation is expected in Lab 2 and will be addressed in later labs. 
section-01
Conclusion
Goals achieved:
Linearizability + Exactly-once: one-at-a-time processing on primary, backup-first apply, AMO dedup, and view-checked messages ensure a single global order and no double execution. 
l04-lab-2-ta
 
l2-rpc
Single active primary: enforced by the six rules (wait-for-backup, non-primary reject, view sequencing, primary ack gating). 
section-01
Consistent backup: forwarding every operation (reads included for this lab) and atomic state transfer on backup changes. 
l3-pb-2
Limitations:
ViewServer is a single point of failure; if it halts, the system stalls. 
section-01
If the primary dies before acknowledging its view, VS may spin and not advance (design weakness acknowledged in the lab). 
section-01
Throughput is limited (explicitly handling one request at a time). 
l04-lab-2-ta
If you want, I can drop this into your exact course .docx/.md template tables (Messages/Timers per-row) and trim wording to the line length you need for Gradescope. The content above already follows the template headings precisely.

