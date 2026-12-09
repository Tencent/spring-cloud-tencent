# Spring Cloud Tencent 无损上下线示例

## 下线回调

无损服务实例通过声明 `LosslessOfflineCallback` Bean 注册下线回调。在 Polaris 实例注销前，SCT
会按照 Spring 顺序，在 `/offline` 请求的调用线程上依次执行这些回调。示例回调仅记录实例信息。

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

请在本机调用 `/offline`。在 `continue` 模式下，回调失败会被记录到日志，随后继续注销实例。在
`abort` 模式下，回调失败会阻止实例注销。

总超时是所有回调共享的时间预算，单位为毫秒。SCT 会在每个回调开始前以及最后一个回调返回后检查
该预算。预算耗尽时，`continue` 模式会跳过尚未执行的回调并继续注销，`abort` 模式会阻止注销。
业务副作用不会自动回滚，回调应自行设置客户端超时。
