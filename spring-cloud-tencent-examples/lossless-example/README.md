# Spring Cloud Tencent Lossless Example

## Offline Callback

The lossless callee declares a `LosslessOfflineCallback` Bean. Before the Polaris instance is deregistered,
SCT executes callbacks in Spring order on the `/offline` caller thread. The example callback only logs the
instance identity, so it does not require SOFA Registry or a message queue.

```yaml
spring:
  cloud:
    polaris:
      lossless:
        enabled: true
        offline-callback-enabled: true
        offline-callback-total-timeout: 20000
        offline-callback-failure-mode: continue
```

Call `/offline` from the local host. In `continue` mode, callback failures are logged and deregistration
continues. In `abort` mode, callback failures prevent deregistration. Business side effects are not rolled
back automatically, and callbacks should set their own client timeouts.
