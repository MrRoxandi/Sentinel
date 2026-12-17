# Metrics

**Sentinel 2.2 (expected) · Paper or Velocity.** With config and local host access,
enable the endpoint to read counters from the server.

Sentinel keeps a small in-process registry and can expose it as Prometheus text. The
endpoint is off by default and binds to loopback:

```yaml
metrics:
  enabled: false
  bind: 127.0.0.1
  port: 9100
  path: /metrics
```

```bash
curl http://127.0.0.1:9100/metrics
```

## What is exported

| Name | Type | Meaning |
|------|------|---------|
| `sentinel_active_players` | gauge | Player actors currently tracked by the node |
| `sentinel_challenges_total` | counter | Login cards sent to messengers |
| `sentinel_prompt_delivery_millis` | summary | Time spent handing a card to the channels |
| `sentinel_prompt_failures_total` | counter | Linked channels that got no card after all retries |
| `sentinel_decisions_<outcome>_total` | counter | Player decisions: `approved`, `denied`, `banned`, `expired`, `cancelled`, `disconnected` |
| `sentinel_timeouts_<stage>_total` | counter | `channel` startup, `delivery` per card, `gate` waiting for a verdict, `challenge` waiting for the player, `approval` waiting for the second admin, `grant` waiting for session persistence, `setup` waiting for an enrollment code, or `dialog` Paper's outer deadline |
| `sentinel_sessions_granted_total` | counter | Sessions actually written to storage |
| `sentinel_login_confirm_millis` | summary | Time from the card being created until the session is granted |

There are no per-player labels, so the output cannot be used to enumerate accounts. The
registry lives in memory: counters start from zero on every restart, which is normal for a
Prometheus scrape target.

## Notes

- The endpoint is plain HTTP. Put it behind a private network or a reverse proxy with TLS
  when it is not loopback.
- A failure to bind the port is logged and does not disable the plugin.
- `sentinel_decisions_*` counts closed challenges. Session reuse and policy exemptions
  do not open a challenge. One login can have multiple delivery timeouts; do not sum stage
  counters to count players. `/sentinel doctor` prints both breakdowns since startup.

## bStats

Independently of the Prometheus endpoint, Sentinel reports an anonymous server count to
[bStats](https://bstats.org): Java, platform and Sentinel versions, player count and the
storage type. Nothing about players, accounts or links is sent. Turn it off with

```yaml
metrics:
  bstats: false
```

in `config.yml` (restart), or for every plugin in `plugins/bStats/config.yml`.

Next: [compare counters with the login logs](../administration/logging.md#while-running).
