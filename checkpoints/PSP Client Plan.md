# PSP Client Plan

*Working reference for the orchestrator's PSP boundary. Statuses follow the design reference: **Decided**, **Proposed**, **Open**. Update as decisions are confirmed.*

## 1. Boundary

The PSP client is a thin translator from observable facts to a typed result.

The client may use only:

1. HTTP status code
2. Parsed response body:
   - success: `id`, `state`, `amount`, `currency`, `declineReason`
   - error: `code`, `message`
3. Transport facts: timeout, connection loss, unreadable response

The client must not know:

- which `X-Simulate` mode is attached to a request
- the value of the `X-Simulate` header
- `PENDING:<n>` counters
- that polling decrements a pending counter
- that `RESPONSE_LOST` commits before stalling
- that `DELAY:<ms>` sleeps before DB work
- why the PSP returned `409 INVALID_TRANSITION`

The HTTP layer may attach an `X-Simulate` header. It is injected by a transport
interceptor from a weighted randomizer; the client receives a preconfigured
`HttpClient`/`RestClient` and never reads the header or the generated value. The
worker still reacts only to PSP responses.

**Status: Decided**

## 2. Shape

New package: `com.abdelrahman.orchestrator.client.psp`

```java
PspClient          // interface used by the worker
PspCallResult      // typed result: classification + optional PSP state/snapshot
PspClassification  // CONFIRMED, DECLINED, PENDING, TRANSIENT, IN_DOUBT, HARD_ERROR, BUG
PspState           // PENDING, AUTHORIZED, DECLINED, CAPTURED, VOIDED
HttpPspClient      // RestClient adapter; the only production implementation
```

Interface methods:

```java
PspCallResult authorize(String idempotencyKey, long amountMinor, PaymentCurrency currency);
PspCallResult capture(String idempotencyKey, UUID pspPaymentId, long amountMinor, PaymentCurrency currency);
PspCallResult voidPayment(String idempotencyKey, UUID pspPaymentId, long amountMinor, PaymentCurrency currency);
PspCallResult queryByKey(String idempotencyKey);
```

`DECLINE`, `PENDING`, `TEMP_FAILURE`, `RESPONSE_LOST`, and `DELAY` never appear as methods, parameters, or enum values in this package.

**Status: Decided**

## 3. Config and HTTP

- Base URL: `orchestrator.psp.base-url`, default `http://localhost:8083`
- Connect/read timeouts from config (`orchestrator.psp.connect-timeout`, `orchestrator.psp.read-timeout`); read timeout short enough that a lost/delayed response becomes a client timeout quickly
- Basic auth from existing `orchestrator.credentials.psp.*`
- Use HTTPS outside local dev (not enforced in code)
- Use Spring `RestClient`; never log credentials or full headers
- The simulator currently has no inbound auth, but the orchestrator still sends Basic credentials to satisfy the system requirement
- The simulator header is injected at this layer, not passed through the client API (section 8)

**Status: Decided for config; Open for whether the PSP should enforce auth**

## 4. PSP keys

One key per PSP call, derived from payment ID + attempt number + step:

```text
{paymentId}:{attemptNo}:{AUTHORIZE|CAPTURE|VOID}
```

- Same key when resending the same call within an attempt
- New attempt means new key
- Store in `payment_steps.psp_key`; the unique index is the guard
- Never include timestamps or other changing data

**Status: Decided**

## 5. Case table

| Observable response | Classification | Meaning / worker action |
|---|---|---|
| `200` + `state=AUTHORIZED`/`CAPTURED`/`VOIDED`, fields valid | `CONFIRMED` | Advance the step. Void still gets one query confirmation before terminal `VOIDED`. |
| `200` + `state=DECLINED` | `DECLINED` | Terminal failure. No retry. |
| `200` + `state=PENDING` | `PENDING` | Poll same key later. No knowledge of a counter. |
| `503` + `code=TEMPORARY_FAILURE` | `TRANSIENT` | Retry same key with 10s/30s jitter, cap 3. |
| Timeout, connection loss, `500`, unreadable `200` | `IN_DOUBT` | Query same key. No new attempt. |
| `404` on query | `IN_DOUBT` | Keep polling until hard stop. |
| `404` on fresh write | `HARD_ERROR` | No usable effect. Needs attention. |
| `409 INVALID_TRANSITION` | `IN_DOUBT` | Query by key before deciding. Do not treat as hard refusal. |
| `409 IDEMPOTENCY_KEY_REUSED` | `BUG` | Needs attention, no retry. |
| `400 INVALID_REQUEST` / missing key | `BUG` | Caller error, no retry. |
| `200` with wrong `id`/`amount`/`currency` | `BUG` | Needs attention. Never treat as success. |

Generic `5xx` without a clear temporary code is `IN_DOUBT`, not a definite failure.

**Status: Decided**

## 6. Response validation

- Authorize: validate `amount` and `currency`; store returned PSP `id`
- Capture/void: validate returned `id` equals the stored PSP ID, and `amount`/`currency` are unchanged
- Store raw response JSON in `payment_steps.response_payload`
- Never use POST replay to learn current state; an authorize-key replay can return a stale snapshot
- Use `GET /payments?key=...` for current state

**Status: Decided**

## 7. Worker rules built on top of the client

- In-doubt means query the same key with fixed polling: 3s fast, then 15s; no exponential backoff
- 24h hard stop → `needs_attention`
- Never void a pending operation
- Void response is not proof: `VOID_IN_FLIGHT → VOID_IN_DUBT → query by key → VOID_DONE → VOIDED`
- Capture in doubt cannot post to ledger
- Ledger post only after confirmed capture, keyed by payment ID
- One step in flight per payment

These are orchestrator decisions, not PSP internals.

**Status: Decided**

## 8. Simulation injection

The orchestrator injects `X-Simulate` itself. Injection lives in the
transport layer, not in `PspClient`:

```text
orchestrator/src/main/java/com/abdelrahman/orchestrator/client/psp/simulation/PspSimulationRandomizer.java
orchestrator/src/main/java/com/abdelrahman/orchestrator/client/psp/simulation/PspSimulationInterceptor.java
```

`PspHttpConfig` builds the PSP `RestClient` with auth, timeouts, and the
interceptor. `HttpPspClient` receives only that `RestClient`; it has no
randomizer reference and never reads the header value. The value is generated
inside `ClientHttpRequestInterceptor.intercept`, applied to the request, and
discarded with the request.

It chooses a valid `X-Simulate` header value from weighted options.

Valid emitted values only:

```text
DECLINE
TEMP_FAILURE
RESPONSE_LOST
PENDING:<positive int>
DELAY:<non-negative long>
```

`NONE` is not emitted as a literal because the PSP rejects it. “No simulation” is represented as `Optional.empty()`, meaning no header.

Header applicability:

| Outbound call | Eligible modes |
|---|---|
| authorize | all modes |
| capture, void | `NONE`, `TEMP_FAILURE`, `RESPONSE_LOST`, `DELAY` |
| query (`GET /payments?key=...`) | never sends the header |

Queries never carry the header because the simulator rejects simulation on
queries. `DECLINE` and `PENDING` are excluded from capture/void because the
simulator rejects them there.

Configuration:

```java
record Config(
    boolean enabled,            // false means never inject
    Map<Mode, Integer> weights, // relative weights; 0 disables; NONE means no header
    int pendingCount,           // must be > 0
    long delayMs                // must be >= 0
) {}
```

Default weights:

| Mode | Weight |
|---|---:|
| NONE | 70 |
| DECLINE | 5 |
| TEMP_FAILURE | 5 |
| RESPONSE_LOST | 5 |
| PENDING | 10 |
| DELAY | 5 |

Only the relative proportions matter; they are normalized at selection time. `PENDING` emits `PENDING:<pendingCount>` and `DELAY` emits `DELAY:<delayMs>`.

Environment overrides:

| Environment variable | Default |
|---|---:|
| `PSP_SIMULATION_ENABLED` | `true` |
| `PSP_SIMULATION_WEIGHT_NONE` | 70 |
| `PSP_SIMULATION_WEIGHT_DECLINE` | 5 |
| `PSP_SIMULATION_WEIGHT_TEMP_FAILURE` | 5 |
| `PSP_SIMULATION_WEIGHT_RESPONSE_LOST` | 5 |
| `PSP_SIMULATION_WEIGHT_PENDING` | 10 |
| `PSP_SIMULATION_WEIGHT_DELAY` | 5 |
| `PSP_SIMULATION_PENDING_COUNT` | 3 |
| `PSP_SIMULATION_DELAY_MS` | 25 |

Missing or blank values fall back to the defaults. Invalid integers and invalid
booleans fail fast with the environment variable name in the error. Set
`PSP_SIMULATION_ENABLED=false` to disable injection without changing weights.

`Config.fromEnvironment()` reads the process environment. The no-arg `PspSimulationRandomizer` constructor uses it. `Config.defaultConfig()` returns the same defaults without reading the environment.

Simulation is on by default because the whole platform is simulator-backed. For
a real PSP, set `PSP_SIMULATION_ENABLED=false`.

**Status: Decided**

## 9. Tests

- Stub `PspClient` for worker/state-machine tests
- Mock HTTP tests for every row in the case table
- Randomizer tests:
  - every generated non-empty value matches the valid `X-Simulate` grammar
  - zero-weight modes are never emitted
  - `NONE` emits no header, never the string `"NONE"`
  - `PENDING:<n>` and `DELAY:<ms>` use configured values
  - queries never get a value; capture/void skip authorize-only modes
  - `PSP_SIMULATION_ENABLED=false` emits nothing
  - invalid config is rejected
- Interceptor tests:
  - header is added on authorize
  - no header on query
  - capture/void only receive eligible modes

**Status: Decided**

## 10. Open items

- Whether the PSP simulator should enforce inbound Basic auth
- Whether to add a `psp_payment_id` column to `payments` or keep the PSP ID only in `payment_steps.response_payload`
