# CPU probe: does the Relay's part fit Workers Free?

A throwaway Worker that runs the Relay's side of the hidden rating (section 17 of
`docs/design/anonymous-ratings.md`) on Cloudflare, once in the Worker itself and once in a
SQLite-backed Durable Object, so the CPU each request uses and whether it is refused can be read
from Cloudflare. It is not part of the Relay and holds no player data.

| Path | Work |
|---|---|
| `/w/burn?n=`, `/d/burn?n=` | a busy loop of `n` iterations (about 570,000 a millisecond) |
| `/w/mults?n=`, `/d/mults?n=` | `n` P-256 multiplications by random scalars |
| `/w/ticket`, `/d/ticket` | check a Ticket's request and make the new credential (148 multiplications) |
| `/w/end`, `/d/end` | check an end-of-Game request and make the new credential (96 multiplications) |

Each request parses the fixtures again, as a Relay would parse a request.

```
cd .. && npm install && cd cpu-probe
node fixtures.mjs                 # key and requests -> fixtures.json; times them in Node
npx wrangler dev                  # local check: no CPU limit applies here
npx wrangler deploy               # the account you are logged in to, workers.dev only
node campaign.mjs <url> 50        # every case 50 times
node campaign.mjs <url> drain     # Worker Tickets until refused, then one every 15 s
npx wrangler delete               # when done
```

The CPU time of an invocation comes from Cloudflare. `npx wrangler tail --format json` gives
`cpuTime` and `outcome` for each invocation it does not drop (it drops many at 50 requests in a few
seconds). The GraphQL Analytics API gives the Worker's `cpuTimeP50` to `P999` by `status` in
`workersInvocationsAdaptive`, and the Durable Object's exact `cpuTime` per minute in
`durableObjectsPeriodicGroups` (filter by the namespace id; it lands a few minutes late). To read one
case's mean, run it alone in a clock minute and divide that minute's sum by the request count.
`performance.now()` does not advance during computation in workerd, so the Worker cannot time
itself.

Result of 2026-12-08 on a Workers Free account: `docs/design/anonymous-ratings.md` section 17.
