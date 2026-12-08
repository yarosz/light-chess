# CPU probe: does the Relay's part fit Workers Free?

A throwaway Worker that runs the Relay's side of the hidden rating (section 17 of
`docs/design/anonymous-ratings.md`) on Cloudflare, once in the Worker itself and once in a
SQLite-backed Durable Object, so the CPU each request uses and whether it is refused can be read
from Cloudflare. It is not part of the Relay and holds no player data.

| Path | Work |
|---|---|
| `/w/burn?n=`, `/d/burn?n=` | a busy loop of `n` iterations (about 450,000 a CPU millisecond) |
| `/w/ticket`, `/d/ticket` | check a Ticket's request and make the new credential (148 multiplications) |
| `/w/end`, `/d/end` | check an end-of-Game request and make the new credential (96 multiplications) |

Each request parses the issuer key and both requests from `fixtures.json` again, so its CPU is a
little above what a Relay that keeps its key parsed would spend. It stores nothing and returns
only whether the proof verified, not the new credential. Every `/d/` request goes to one
long-lived object, so a cold object's first request is not measured. To measure precomputed tables
for the fixed points, parse the key once per isolate first, or the tables are rebuilt every time.

```
cd .. && npm install && cd cpu-probe
node fixtures.mjs                     # key and requests -> fixtures.json; times them in Node
npx wrangler@4.24.3 dev               # local check: no CPU limit applies here
npx wrangler@4.24.3 deploy            # the account you are logged in to, workers.dev only
node campaign.mjs <url> 50            # each case 50 times, each in its own clock minute
node campaign.mjs <url> drain         # Worker Tickets until refused, then one every 15 s
npx wrangler@4.24.3 delete            # when done
```

`campaign.mjs` counts a Ticket or end-of-Game request as ok only when the proof verified, the new
credential was made and the multiplication count is the expected one.

The CPU time comes from Cloudflare: `performance.now()` does not advance during computation in
workerd, so the Worker cannot time itself. `npx wrangler@4.24.3 tail --format json` gives
`cpuTime` (ms) and `outcome` for each invocation it does not drop; it drops many at this rate. The
GraphQL Analytics API (`https://api.cloudflare.com/client/v4/graphql`, a token that can read
account analytics) gives the exact Durable Object CPU per minute, in microseconds. Divide a case's
minute by its request count; `results.json` names each case's minute and whether it ended inside it.

```graphql
{ viewer { accounts(filter: { accountTag: "<account id>" }) {
  durableObjectsPeriodicGroups(limit: 60, orderBy: [datetimeMinute_ASC],
    filter: { namespaceId: "<the probe's namespace id>", datetimeMinute_geq: "<first minute>" }) {
    dimensions { datetimeMinute } sum { cpuTime } }
  workersInvocationsAdaptive(limit: 60, filter: { scriptName: "chessfax-cpu-probe", datetime_geq: "<start>" }) {
    dimensions { status } sum { requests } quantiles { cpuTimeP50 cpuTimeP99 } } } } }
```

The periodic sums land a few minutes late. The namespace id is in
`GET /accounts/<id>/workers/durable_objects/namespaces`. The Worker half of a `/d/` request shows
as `clientDisconnected` at under a millisecond even when the client got its answer.

Result of 2026-12-08 on a Workers Free account: `docs/design/anonymous-ratings.md` section 17.
