# areon-order-engine 项目清单

**当前状态**　订单接收、撤单、去重和集群恢复已完成本机三节点演练。全量 Spock 单测已通过，生产环境验收尚未完成。

本清单只覆盖当前工程。已勾选表示代码已实现或所列验证已通过，未勾选表示尚待处理。运行步骤见 [README](README.md)，开发约束见 [AGENTS.md](AGENTS.md)。

[Aeron 架构改造与故障测试待办](TODO.md)

## 1. 工程与部署

- [x] 独立 Maven 工程，JDK 25、Spring Boot 4.1.4、Aeron 1.49.0。版本以 [pom.xml](pom.xml) 为准。
- [x] 五个模块分工明确。`common` 定义公共响应与错误码，`protocol` 管理 SBE，`autoconfigure` 管理客户端、节点生命周期及共用 MVC 组件，`gateway` 接收 HTTP，`node` 执行状态机。
- [x] 网关使用 Spring MVC 和虚拟线程。网关与节点独立运行，节点不依赖网关在线，网关不读写节点磁盘。
- [x] [公共 YAML](config/application.yaml) 与 [网关配置](config/application-gateway.yaml)、节点配置分离。默认网关端口 8180，节点 0、1、2 的管理端口依次为 8190、8191、8192。
- [x] 本地用 [local-tokens.ps1](local-tokens.ps1) 管理开发令牌。部署时分别注入 `ORDER_TOKEN` 和 `ADMIN_TOKEN`，两者不同且至少 32 字符。节点仅需管理令牌。

## 2. HTTP、鉴权和错误处理

- [x] 固定路径，禁止 `@PathVariable`。查询参数与请求体分开，业务统计按 HTTP 方法和固定路径聚合。接口文档采用 EasyYapi Javadoc，调用样例见 [gateway.http](gateway.http)。
- [x] MVC 拦截器读取 `@TokenVerify`。方法注解优先，未声明时要求 ADMIN。校验 Bearer 令牌，ORDER 和 ADMIN 不可互换。当前没有请求签名或会员身份认证。
- [x] Controller 处理入参和响应映射。网关 OrderService 提交指令、记录交易回执，ReplyMapper 统一转换结果。
- [x] 应用层统一返回 HTTP 200 和 `ServerRsp<T>`。先检查整数 `code`，成功为 0。公共错误用 `BaseErrorCode`，业务枚举实现 `ErrCode`，通过 `BizException` 传递。号段按约定管理。网关返回 99993 时记录方法、路径、错误码和异常链，异步业务异常单独处理。
- [x] 同步和异步业务异常由 `ServerRsp.from(BizException)` 统一转换，公开扩展字段位于 `extendData`，值为字符串，未提供时返回空对象。回执和参数校验明细继续使用 `data`。Java 原生序列化跳过 `BizException.extendData`，反序列化后返回空映射。
- [x] 未支持的 HTTP 方法返回 `99991 请求格式非法`，参数错误返回 `100400`。意外异常在 server.log 记录异常、堆栈与根因，客户端只收到 `100500 系统错误`。其他编码见 [错误码表](README.md#gateway-统一响应与业务异常)。

| 接口 | 令牌 | 验收要点 |
| --- | --- | --- |
| POST /orders | ORDER | 下单，JSON 请求体上限 4096 字节，同号同内容幂等，同号不同内容冲突 |
| POST /orders/cancel | ORDER | 校验订单号和会员号，重复撤单保持已撤销状态 |
| GET /cluster/status | ADMIN | 经共识查询状态，避免高频轮询 |
| POST /cluster/snapshot | ADMIN | ACCEPTED 仅表示受理，另行检查快照落盘 |
| PUT /cluster/snapshot/auto | ADMIN | 传入整数 intervalSeconds，0 停用，上限 86400 秒 |
| GET /member/status | ADMIN | 本机成员编号和角色，单凭角色不能确认追赶完成 |
| GET /member/recordings | ADMIN | 本机录制元数据 |
| GET /member/snapshots | ADMIN | 本机有效的服务快照和共识快照配对 |

## 3. 集群、协议与恢复

- [x] 三节点集群通过客户端连接 Leader。每个客户端的发送线程独占会话、SBE 编解码器及缓冲区。默认队列容量 1024、在途上限 128，背压重试复用原帧和关联编号。
- [x] `correlationId` 只关联客户端回执，`orderId` 用于全局幂等。提交结果未知时按原订单重试，包括原 timestamp。撤单后不复用订单号。集群按共识日志定序。
- [x] [trading.xml](protocol/src/main/resources/trading.xml) 定义命令、回执和快照头。节点通过 `SessionCommands` 选择执行策略，旧版模板 10 与新版指令共享业务处理逻辑。协议变动须验证历史记录并说明回退限制。
- [x] 首笔订单初始化自动快照间隔，默认 60 秒。配置变更经共识复制，集群定时器驱动，Leader 触发，状态未变化时跳过。关闭网关后仍可执行。
- [x] `OrderSnapshot` 还原原单、撤单和定时器配置并校验 CRC32C，Aeron 重放后续日志。已覆盖旧版模板 10、空账本和缺失校验尾帧。手动快照按节点核对同任期、同位置的快照配对及覆盖位置。旧节点追赶期间避免继续停机，三节点需保持两个可参与共识的成员。

## 4. 日志、长度与脱敏

- [x] SLF4J 接口、Lombok `@Slf4j`、Log4j2 输出。按实例目录隔离，Logger 和文件名不拼接应用名。启用控制台、每日或 100 MB 滚动、gzip 压缩，滚动时清理超过 30 天的归档。
- [x] `access → access.log` 统一 INFO，含失败和状态轮询。按 HTTP 状态与业务码筛选。关掉 INFO 时跳过访问日志过滤器。
- [x] `server → server.log` 记录启动、连接、选主、快照、恢复和异常。`data → data.log` 以固定 8 列记录订单回执与 Leader 实时处理结果。恢复依赖 Archive 和快照。
- [x] [AccessLogFilter](autoconfigure/src/main/java/com/example/aeron/spring/autoconfigure/framework/AccessLogFilter.java) 在 Servlet 字节流上采集，使用实际 URI，查询串单列。不依赖订单对象、反射字段路径或重复序列化。日志副本不改变原始请求和响应。
- [x] 正文仅支持同步、未压缩的 UTF-8 JSON 对象与数组。仅从响应有限前缀读取顶层整数 code，未找到记为 `-`。不完整 JSON 隐藏正文。不支持异步流、Reader 和 Writer 正文采集。
- [x] 请求体和 URL 参数共用 `request-enabled`、`request-allowlist`、`request-max-bytes`。请求和响应详情的白名单独立配置。当前网关对 /cluster/status、/cluster/snapshot/auto、/orders、/orders/cancel 开启请求和响应详情，节点默认关闭。两侧默认每列 2048 字节，无独立字段白名单。
- [x] access.log 保持下列 18 列。先按竖线分列，再解码。req 和 rsp 解码后按 JSON 解析。requestParam 先拆键值对再解码，保留重复键和顺序。解析细节见 [日志字段与解析](README.md#日志字段与解析)。

```text
timestamp|service|event|level|method|path|http|code|elapsedUs|reqTruncated|rspTruncated|req|rsp|requestParam|requestParamTruncated|requestBodyLength|requestParamLength|rspBodyLength
```

- [x] 正文按 Servlet 实际读写的原始字节数计数，查询串按解码前的 UTF-8 字节数计数。脱敏、转义和折叠不改变长度。超限写 `-`，对应标记为 true。未采集为 -1，空流为 0。
- [x] [MaskMode](autoconfigure/src/main/java/com/example/aeron/spring/autoconfigure/framework/MaskMode.java) 通过 `trading.access-log.mask-mode` 全局二选一。请求、响应和查询参数共用同一模式，无接口级或字段级策略。
- [x] [敏感键匹配](autoconfigure/src/main/java/com/example/aeron/spring/autoconfigure/framework/JsonLogBody.java) 按完整字段名匹配，忽略大小写。JSON 与 URL 参数共用同一份集合，新增敏感键需显式登记。标准响应先取顶层整数 code，再从 data 开始脱敏，复用同一个 Jackson 解析器。乱序响应保留外层敏感字段保护。未匹配字段可能原样输出。

| 模式 | 输入 13812345678 | 输入 1234 | 规则 |
| --- | --- | --- | --- |
| REMOVE（默认） | `******` | `******` | 保留字段名，值固定六个星号 |
| PARTIAL | `13******78` | `******` | 保留首尾各两个 Unicode 字符，中间固定六个星号 |

长度不超过四个字符的值及命中的对象、数组、布尔值和 null 全部写为 `******`。PARTIAL 会暴露凭证首尾，含凭证的环境建议保持 REMOVE。

## 5. 验收记录与待办

| 检查 | 最近结果 | 证据或复现方式 |
| --- | --- | --- |
| 测试框架 | 11 个 Spock 规格，Groovy 5，JDK 25 | [单元测试](README.md#单元测试) |
| 全量单测 | Surefire 报告 127 项全部通过，无跳过 | 在根目录运行 `mvn -o clean verify`，本机已缓存依赖 |
| 网关与三节点演练 | 已通过，使用全量测试通过的构建 | [run.ps1](run.ps1) 与 [隔离配置](config/application-smoke.yaml) |
| 日志回归 | 已验证 18 列、INFO、分块、隐藏、超限、重复键、脱敏、长度及 JSON 解析异常的原始消息和堆栈 | AccessLogFilterSpec、JsonLogBodySpec、脚本 Assert-AccessLengths |
| 客户端超时与切换 | 单笔超时隔离，原生 Leader 切换，背压时复用请求帧 | `.\run.ps1 -Failover` 连续两轮停止 Leader，0 → 1 → 0，sessionId 保持 1，重连 0 次，重试后共 160 笔唯一订单 |
| 交易与恢复 | 已验证并发回执、幂等、撤单、Leader 切换、节点追赶、无网关自动快照和冷启动恢复 | 冷启动从 65 笔订单的快照恢复，重放新增的第 66 笔，并核对撤单与定时器配置 |

- [x] [BizException](common/src/main/java/com/example/aeron/spring/common/base/BizException.java) 所有构造入口统一拒绝成功码 0，包括自定义 ErrCode。其他整数码原样传递，见 [ErrorCodeSpec](common/src/test/groovy/com/example/aeron/spring/common/base/ErrorCodeSpec.groovy) 和 [BizExceptionSpec](gateway/src/test/groovy/com/example/aeron/spring/gateway/framework/BizExceptionSpec.groovy)。
- [x] 在项目根目录依次运行 `mvn -o clean verify` 和 `.\run.ps1 -Smoke`，未排除任何用例。
- [ ] 上线前演练跨机网络分区、真实断电、备份恢复和版本升级。逐节点发布前确认集群多数派、日志追赶进度和业务健康。
- [ ] 验证订单常驻内存的容量边界、Archive 保留策略、磁盘告警和长期负载。日志 30 天清理规则不覆盖 Archive。
- [x] 完成 [访问日志 JMH 微基准](benchmarks/README.md)，覆盖 1、10、100 KiB 的业务码提取、单字段脱敏和 2 KiB 限长响应采集，记录平均耗时与分配量。另对 UTF-8 解码、首字段提取、末尾查找和正文重建分开测量，并对比直接匹配字节、Jackson 和字符串前缀三种业务码提取方式。
- [ ] 量化日志开关与脱敏对分配量、GC、吞吐量、P99 和 P999 的影响。当前没有本项目的性能验收结论。

范围说明：撮合、风控、外部成交回报、Kafka 接入、WebFlux 网关、Header 采集与裁剪、独立 job.log 和 audit.log 均未列为已交付功能。
