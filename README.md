# areon-order-engine

[项目清单与验收记录](PROJECT_CHECKLIST.md)

JDK 25、Maven 3.9.9、Spring Boot 4.1.4、Aeron 1.49.0、Log4j2。用 IDEA 单独打开本目录的 pom.xml。这里的五个模块可以整体移出父目录，构建时 Maven 自行下载 SBE 工具。支持读取本工程上一版的统一 Command 记录和快照。不要使用 aeron-learning 示例的状态目录。

## 外部 YAML 配置

日常修改 [config/application.yaml](config/application.yaml)。网关和节点从工作目录的 `config/` 读取同一份配置，修改后重启相应进程即可，无需重新构建。请从本工程根目录运行命令。部署到其他目录时，将 `config/` 一并放在进程的工作目录下。

| 配置项 | 用途 |
| --- | --- |
| [application-gateway.yaml](config/application-gateway.yaml) | 网关 HTTP 端口 |
| [application-node-0.yaml](config/application-node-0.yaml)、[application-node-1.yaml](config/application-node-1.yaml)、[application-node-2.yaml](config/application-node-2.yaml) | 每个节点独立设置 trading.node.id 和 server.port |
| `trading.cluster` | 成员地址与 Aeron 基准端口 |
| `trading.client` | 连接、队列、在途请求和初始快照间隔 |
| `trading.node` | 数据目录、同步级别和日志 term 大小 |
| `logging.level` | Log4j2 日志级别 |

`run.ps1` 为每个 JVM 指定角色 Profile。Spring Boot 加载 YAML，监听成功后通过 WebServerPortFileWriter 写出实际端口，脚本从 target/ports 获取本次进程的地址。显式传入的脚本端口参数优先。`run.ps1 -Smoke` 追加 smoke Profile，加载 [application-smoke.yaml](config/application-smoke.yaml)，使用隔离端口和临时状态目录。本机脚本使用回环地址和三个节点。多机环境请单独运行 JAR。

## 单元测试

各模块统一使用 Spock 2.4，测试源文件放在 `src/test/groovy` 下，包名与被测类对应，类名以 `Spec` 结尾。父 POM 统一配置测试依赖、GMavenPlus 和 Surefire，使用项目 JDK 25 编译。Spock 通过 JUnit Platform 运行，Groovy 和 Spock 仅用于测试。

在项目根目录运行 `mvn test` 执行单测。单独检查日志采集可使用以下 PowerShell 命令。

```powershell
mvn -pl autoconfigure -am test '-Dtest=AccessLogFilterSpec,JsonLogBodySpec' '-Dsurefire.failIfNoSpecifiedTests=false'
```

各模块的测试报告位于 `target/surefire-reports`。参数化用例会展开多组数据。三节点演练需要先构建网关和节点 JAR。以下两种模式均使用隔离的数据目录和临时令牌，共用默认演练端口，请依次运行。

- `.\run.ps1 -Smoke` 覆盖常规下单、故障切换、快照和重放。
- `.\run.ps1 -Failover` 在并发下单期间停止本轮启动的 Leader，连续执行两轮。每轮 80 个订单号，已确认的订单必须返回 DUPLICATE，结果未知的订单按相同参数重试并验证幂等。要求原集群会话保持有效、网关重连次数为零，并在三节点均记录新快照后再进行下一轮。此场景模拟进程退出，未模拟网络分区。

访问日志的字符串查找、Jackson 流式解析和实际限长路径可单独运行 [JMH 基准](benchmarks/README.md)。

## 首次启动

在本目录的 PowerShell 运行以下命令。首次构建需要连接 Maven 仓库。演练自动生成临时凭证，创建独立目录和四个 JVM，退出时停止本次进程。

```powershell
mvn clean verify
.\run.ps1 -Smoke
```

演练默认使用 HTTP 18331、节点管理 18332 至 18334、Aeron 基准端口 33500。正常启动使用 8180、8190 至 8192、31000。可以用 `-HttpPort`、`-MemberPort`、`-BasePort` 同时覆盖。演练会强制停止 Leader 和网关，务必选择一组空闲端口。演练数据在 target/check-*，常规数据在 state/member-*。异常退出后等待至少 12 秒再使用同一数据目录。

本机 Windows 直接运行 `./run.ps1` 即可。缺少令牌时脚本会在用户目录生成 `~/.areon-order-engine/tokens.properties`，后续重复使用。IDEA 首次启动前可单独运行 `./local-tokens.ps1`，将工作目录设为工程根目录。外部 application.yaml 自动读取令牌，环境变量优先。正式部署请通过密钥管理服务注入两个独立的高熵令牌，不要复制本地凭证。

```powershell
.\local-tokens.ps1
Start-Process powershell -ArgumentList '-NoExit','-File','.\run.ps1'
$admin = @{Authorization="Bearer $env:ADMIN_TOKEN"}
$trade = @{Authorization="Bearer $env:ORDER_TOKEN"}
$base = 'http://127.0.0.1:8180'
Invoke-RestMethod "$base/cluster/status" -Headers $admin
$body = @{
    orderId=10001; memberId=9; symbolId=7; price=1200; quantity=10
    timestamp=1780000000000; side='BUY'; orderType='LIMIT'; timeInForce='GTC'
} | ConvertTo-Json -Compress
Invoke-RestMethod "$base/orders" -Method Post -Headers $trade -ContentType application/json -Body $body
Invoke-RestMethod "$base/cluster/snapshot/auto" -Method Put -Headers $admin -ContentType application/json -Body '{"intervalSeconds":30}'
$ticket = Invoke-RestMethod "$base/cluster/snapshot" -Method Post -Headers $admin
$ticket
8190..8192 | ForEach-Object {
    Invoke-RestMethod "http://127.0.0.1:$_/member/status" -Headers $admin
    Invoke-RestMethod "http://127.0.0.1:$_/member/snapshots" -Headers $admin
}
```

在启动窗口按 Ctrl+C 停止本机进程组。脚本用于本地演练，直接终止子进程。长期部署请由进程管理器分别托管四个 JVM，正常停机给 Spring 留出关闭时间。不要同时用脚本和进程管理器启动相同的节点。

IDEA 可使用工程的 `.run` 配置，依次启动 node-0、node-1、node-2 和 gateway。它们已配置 JDK 25 所需的模块开放参数。可执行 JAR 已通过 Manifest 声明该参数。单独启动 Gateway 时，若集群未运行，网关将持续重连。不要同时使用脚本和 IDEA 启动同一组进程。

## 模块与部署边界

| 模块 | 职责 |
| --- | --- |
| common | 公共响应、业务异常、日志常量与快照边界，运行时不依赖 Spring 或 Aeron |
| protocol | trading.xml 定义 SBE 命令、回执和快照头，Order 负责字段约束 |
| autoconfigure | Spring Boot 按角色创建客户端或节点运行时，绑定配置，管理生命周期和鉴权 |
| gateway | 虚拟线程 MVC，独立 Aeron 客户端，队列限流与请求 ID 匹配 |
| node | 独立 JVM 中的共识模块、Archive、订单状态机、集群定时器和只读管理 HTTP |

网关不访问节点磁盘。节点无须连接网关。HTTP 线程将指令放入有界队列。每个 TradingClient 的 `trading-ingress` 线程独占 Aeron 会话、关联编号和 SBE 编解码器。取出指令后分配 `correlationId`，在复用的直接缓冲区中编码。背压重试沿用同一帧和编号，发送成功后可复用缓冲区，允许多笔请求在途。编号只在当前客户端实例内关联回执，切换 Leader 时继续递增。单笔请求超时仅释放该请求的在途额度，已发送的订单结果未知，网关不会自动重发。切换时客户端持续轮询 AeronCluster，等待原生会话恢复，失效后才重连。orderId 是集群全局幂等键，由调用方分配，重试时保持所有字段不变，包括 timestamp。

可执行 JAR 各自包含所需依赖。在三个独立终端分别指定 0、1、2 和不同的管理端口，第四个终端启动网关。各进程需要 ADMIN_TOKEN，网关还需要 ORDER_TOKEN。

```powershell
$open = '--add-opens=java.base/jdk.internal.misc=ALL-UNNAMED'
java $open -jar node/target/node-1.0.0.jar --spring.profiles.active=node-0
java $open -jar node/target/node-1.0.0.jar --spring.profiles.active=node-1
java $open -jar node/target/node-1.0.0.jar --spring.profiles.active=node-2
java $open -jar gateway/target/gateway-1.0.0.jar --spring.profiles.active=gateway
```

## 配置

两个应用各自包含 application.yml。可以用外部 YAML、环境变量或命令行覆盖。自动配置通过 META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports 加载，默认不开启角色。只引入 autoconfigure 时，节点模式还需提供一个 ClusteredService Bean。应用自带配置分别开启对应角色和访问控制。

| 配置 | 默认值 | 含义 |
| --- | --- | --- |
| trading.cluster.hosts | 三个 127.0.0.1 | 有序成员列表，全部进程必须一致，至少三个奇数成员 |
| trading.cluster.base-port | 31000 | 每个成员预留 100 个端口，客户端 UDP 入口为基准值 + 100 × ID + 2 |
| trading.node.id | 必填 | 从 0 开始，与 hosts 顺序对应 |
| trading.node.directory | ./state | 每个节点追加 member-ID，使用持久卷并独占目录 |
| trading.node.sync-level | 2 | 传给 Archive 数据、目录索引和共识文件的同步级别，0 至 2 |
| trading.node.term-length | 16m | 集群日志 term 大小，已有数据不要随意修改 |
| trading.client.egress | 127.0.0.1:0 | 集群能回送到的网关 UDP 地址 |
| trading.client.queue-capacity / max-in-flight | 1024 / 128 | 排队上限和在途上限 |
| trading.client.request-timeout / connect-timeout / reconnect-delay | 5s / 3s / 500ms | 请求超时、连接超时、重连等待 |
| trading.client.initial-snapshot-seconds | 60 | 首笔订单通过共识日志初始化，多个网关应统一设置 |
| trading.access.admin-token / order-token | ADMIN_TOKEN / ORDER_TOKEN | 至少 32 字符且不同，节点只需管理令牌 |

跨机部署时，将所有进程的 trading.cluster.hosts 替换为相同顺序的可路由地址，设置网关 trading.client.egress 为节点可访问的网关地址和固定 UDP 端口。管理 HTTP 默认只绑定回环地址。生产环境需把 Aeron UDP 放在隔离网络，限制节点及客户端来源。HTTP Bearer 令牌不保护 Aeron UDP。对外 HTTP 需要 TLS、请求限流和身份授权。

## 模块内部分层

统一包前缀为 `com.example.aeron.spring`。网关和节点的启动类位于各自模块根包，两个自动配置入口保留在 `autoconfigure` 根包。子包的 `package-info.java` 说明职责。

| 模块 | 子包 | 职责 |
| --- | --- | --- |
| gateway | service | OrderService 提交下单、撤单指令并记录集群回执 |
| gateway | controller / model | OrderController 和 ClusterController 提供 HTTP 接口，model 定义请求、校验和订单错误码 |
| gateway | framework | MVC 配置、请求和响应处理、访问日志与日志参数 |
| node | controller / model | MemberController 返回成员状态、录制记录和快照信息 |
| node | service | OrderService 和 Ledger 执行状态转换，OrderSnapshot 读写业务快照，Aeron 负责增量日志重放，MemberQueryService 负责本机只读查询 |
| autoconfigure | config / client / node | 配置绑定、客户端通信、集群节点生命周期 |
| autoconfigure | framework | 两个应用共用的 MVC 异常处理 |
| protocol | model / codec / utils | Order、线程独占的 CommandEncoder 和静态 Frames 工具 |

迁移时需更新 Java 引用并重新编译。常用类型为 `autoconfigure.client.TradingClient`、`protocol.model.Order`、`protocol.codec.CommandEncoder` 和 `protocol.utils.Frames`。撤单请求改用 `gateway.model.CancelRequest`。节点响应类型移至 `node.model`，分别为 `MemberStatus`、`RecordingEntry`、`SnapshotInfo`。HTTP 字段、SBE 模板和已有录制目录保持不变。

## 公共层包结构

公共模块的根包为 `com.example.aeron.spring.common`。各包的 `package-info.java` 说明职责、依赖方向和适用范围。

| 包 | 内容 | 引用方 |
| --- | --- | --- |
| [common.base](common/src/main/java/com/example/aeron/spring/common/base/package-info.java) | ErrCode、BaseErrorCode、BizException、ServerRsp | 网关和需要标准错误处理的业务模块 |
| [common.constants](common/src/main/java/com/example/aeron/spring/common/constants/package-info.java) | SnapshotInterval 定义快照间隔边界，LogConst 提供 SLF4J 日志入口 | 网关、客户端、节点 |

两个子包彼此独立。只在一个类中使用的常量就近定义。环境相关的值由 YAML 提供，SBE 消息类型由 trading.xml 管理。

升级公共模块时，将旧的 `com.example.aeron.spring.common` 下四个基础类型的 import 改为 `com.example.aeron.spring.common.base` 并重新编译。Maven 坐标不变。

## Gateway 统一响应与业务异常

MVC 拦截器在读取请求体前校验 Authorization 请求头中的 Bearer 令牌。OrderController 使用 `@TokenVerify(ORDER)`，ClusterController 和 MemberController 使用 `@TokenVerify(ADMIN)`。方法注解优先于类注解。两类令牌不可互换，未标注的 MVC 处理器仍要求管理令牌。

网关和节点管理接口统一返回 HTTP 200 和 `ServerRsp<T>`，调用方先检查 `code`，再读取 `data`。节点状态从 `data.id`、`data.role` 读取，快照和录制列表从 `data` 读取。鉴权失败时请求仍会被拦截，响应 `code` 为 `100001`。

响应体的 `code` 是 JSON 整数。Java 的 `ErrCode.getCode()`、`BizException.getCode()` 和 `ServerRsp.getCode()` 均返回 `int`。成功判断使用 `code === 0`。

按约定，`0–9999` 留给系统，`BaseErrorCode` 定义跨模块公共码，订单沿用 `20000–29999`，`2001xx`（`200100–200199`）预留给后续业务。各模块自行协调分配，运行时不校验号段。`0` 表示成功，不能用于抛出 `BizException`。

| 分类 | code | 含义 |
| --- | --- | --- |
| 成功 | 0 | 具体结果见 data.result |
| 认证 | 100001 | 未登录，含 Bearer 令牌缺失或无效 |
| 请求校验 | 100400 | 参数错误，字段明细见 data |
| 系统 | 100500 | 系统错误 |
| 系统 | 99999 | 系统故障 |
| 认证 | 99998 | 验签错误（当前仅校验 Bearer 令牌，尚未启用验签） |
| 请求格式 | 99997 / 99996 / 99995 | JSON 错误 / 请求体超限 / 媒体类型错误 |
| 系统运行 | 99994 / 99993 / 99992 | 队列满 / 服务不可用或提交结果未知 / 快照控制忙 |
| 请求格式 | 99991 | 请求格式非法（接口不支持该 HTTP 方法） |
| 订单 | 20001 / 20002 | 订单不存在或会员不匹配 / 订单冲突 |

其他模块依赖 `com.example.aeron.spring:common:1.0.0` 即可实现 `ErrCode`，独立项目先将 common 安装到本地 Maven 仓库或发布到团队仓库。请给每个业务域分配不同码段。

```java
import com.example.aeron.spring.common.base.ErrCode;

enum AccountError implements ErrCode {
    LOCKED;
    public int getCode() { return 30001; }
    public String getMsg() { return "账户已锁定"; }
}

// 在业务方法内使用
throw AccountError.LOCKED.exception(Map.of("redirectUrl", "/unlock"));
```

同步和异步的 `BizException` 统一通过 `ServerRsp.from(error)` 返回。错误码和消息取自创建异常时的值，原始异常链只用于服务端诊断。上例返回以下内容。

```json
{"code":30001,"msg":"账户已锁定","data":null,"extendData":{"redirectUrl":"/unlock"}}
```

**调用方迁移**　原先从 `data` 读取的业务异常扩展信息改从 `extendData` 读取。键和值均为字符串，例如请求体超限返回 `extendData.maxBytes` 为 `"4096"`。未提供扩展信息时返回空对象 `{}`。仅传入可公开的标量值。订单回执、节点查询结果和 MVC 参数校验明细仍在 `data` 中。需要同时提供业务数据及扩展字段时使用 `ServerRsp.of(error, data, extendData)`。
网关因会话不可用、异步调用失败或线程中断返回 99993 时，在 server.log 中搜索 `Gateway request failed` 可查看 HTTP 方法、路径、业务码和异常堆栈。异步返回的业务异常保留原错误码。

## 查看参数和调试接口

按 [EasyYapi Java 注释规范](https://www.cnblogs.com/wandoubaguo/p/17201205.html) 维护接口。OrderController 和 ClusterController 的 `@module gateway` 和 MemberController 的 `@module node` 分别对应两个 YApi 项目，导出时在插件中分别配置项目 Token。不要将 HTTP 鉴权令牌用作 YApi 项目 Token。

- 类注释前两行写分类名和职责，补充 `@module`、`@author`、`@date`。
- 方法首行写接口名，第二行写说明，使用 `@param` 和 `@return {@link 类型}` 描述参数和回执。
- `record` 的字段说明统一写在类型 JavaDoc 的 `@param` 中，参数名与组件名一致。类型引用使用 `{@link ...}`，组件列表只保留声明和 Jakarta Validation 注解。
- 只有废弃、忽略或多态字段等场景才使用相应的 `@deprecated`、`@ignore` 或 `@maybe`。

接口文档维护在 JavaDoc 中。使用 IDEA 的 [EasyYapi](https://github.com/tangcent/easy-yapi) 选中 OrderController、ClusterController 和 MemberController 导出到 YApi。导出前在插件中配置目标服务和项目凭证。网关和节点使用不同的端口。方法首行是标题，正文说明鉴权和请求示例，参数与返回值由 Spring MVC 签名及 JavaDoc 描述。

| 方法和路径 | 令牌 | 请求体 |
| --- | --- | --- |
| GET /cluster/status | ADMIN_TOKEN | 无 |
| POST /cluster/snapshot | ADMIN_TOKEN | 无 |
| PUT /cluster/snapshot/auto | ADMIN_TOKEN | `{"intervalSeconds":30}`，整数秒 0～86400，0 停用 |
| POST /orders/cancel | ORDER_TOKEN | `{"orderId":10001,"memberId":9}` |
| POST /orders | ORDER_TOKEN | 见 [gateway.http](gateway.http) 的完整订单示例 |

有请求体时选择 JSON，设置 `Content-Type: application/json`。IDEA HTTP Client 的示例从 IDE 进程环境变量取令牌。仅运行 Gateway 的本地凭证脚本不会改变已打开的 IDEA 的环境。

接口文档无需启动应用。业务和管理接口均要求对应令牌。

## SBE 模板与升级

[trading.xml](protocol/src/main/resources/trading.xml) 使用 schema 42，保留原有消息布局并新增独立模板。下表的字节数包含 8 字节 SBE 消息头，未包含 Aeron 帧头、对齐和网络开销。

| templateId | 模板 | 字节 | 用途 |
| --- | --- | ---: | --- |
| 10 | LegacyCommand | 72 | 旧命令与快照读取兼容 |
| 11 | OrderReport | 41 | 保留原 Receipt 布局，按 correlationId 关联回执 |
| 12 | Checkpoint | 32 | 快照元数据 |
| 20 | NewOrder | 71 | 下单及首笔订单初始化策略 |
| 21 | CancelOrder | 32 | 撤单，校验订单号和会员号 |
| 22 | QueryStatus | 16 | 查询状态 |
| 23 | SnapshotConfig | 20 | 修改间隔 |
| 24 | TakeSnapshot | 16 | 手动触发 |

升级前备份数据。暂停写入并停止旧 Gateway，统一升级所有节点后再启动新 Gateway。旧节点无法处理新模板，禁止混合版本接收新指令。新快照依次包含 Checkpoint、原始订单、撤销标记和 CRC32C。一旦写入新格式，不能直接回退旧程序。

## 接口语义与恢复

* POST /orders/cancel 使用 ORDER_TOKEN，JSON 示例 `{"orderId":10001,"memberId":9}`。首次撤销返回 CANCELLED，重复撤销或原样重发已撤订单返回 ALREADY_CANCELLED。订单不存在或会员号不匹配返回 `code=20001`。撤单不释放订单号，count 为累计接收的唯一订单数，包含已撤订单。会员号用于核对订单归属，当前共享令牌不能证明调用方的会员身份。

* POST /orders 只接受订单令牌。JSON 最大 4096 字节。price 使用调用方统一约定的整数价格单位，市价单为 0，限价单为正。`code=0` 时，`data.result` 为 `CREATED` 表示新增，`DUPLICATE` 表示完全重复。`code=20002` 表示同 ID 内容冲突，`99994` 表示排队已满，`99993` 表示服务不可用或提交结果未知。只用原始订单重试。
* GET /cluster/status 使用管理令牌，经过共识提交后返回订单总数、日志位置、Leader 和间隔。该查询写入日志，避免高频轮询。首次初始化前间隔为 -1。
* PUT /cluster/snapshot/auto 设置 0 至 86400 秒，0 停用。配置指令和订单一起复制。定时器由共识模块恢复，只有 Leader 发起快照，订单和撤销状态均未变时跳过。快照 CRC32C 仅覆盖快照内容，恢复时验证。
* POST /cluster/snapshot 返回 `code=0` 且 `data.result=ACCEPTED` 表示 Leader 接受了触发请求，`code=99992` 表示控制忙。通过每个节点 GET /member/snapshots 检查有效服务快照和共识快照是否在同一任期和位置配对。三节点均出现覆盖请求 position 的快照才可认为全部完成。GET /member/recordings 查看本机 RecordingLog 元数据，GET /member/status 只返回成员号及角色。
* 冷启动先恢复最近有效快照，再重放后续日志。演练覆盖 64 笔并发、重复和冲突、手动快照、切主、追赶、离线网关自动快照、恢复 65 笔后重放第 66 笔。发布时一次只重启一个节点，核实其已追平且集群有多数派，再继续下一台。角色接口本身无法证明已追平。

## Gateway 和节点日志

SLF4J Logger 固定为 `server`、`access`、`data`，文件名分别为 `server.log`、`access.log`、`data.log`。服务日志和访问日志分别使用 `@Slf4j(topic = LogConst.SERVER_LOG)` 和 `@Slf4j(topic = LogConst.ACCESS_LOG)`，网关订单服务使用 `@Slf4j(topic = LogConst.DATA_LOG)`，节点订单服务通过静态导入的 `LogConst.dataLog` 记录交易数据。

[Gateway](gateway/src/main/resources/log4j2-spring.xml) 和 [Node](node/src/main/resources/log4j2-spring.xml) 使用 Log4j2 的 PatternLayout。每个进程独占一个目录，四个目录为 `logs/gateway/`、`logs/node-0/`、`logs/node-1/` 和 `logs/node-2/`。同机部署多个网关时，为每个实例指定独立的 `logging.file.path`。演练使用 `target/check-*/logs/`。

| 固定文件名 | 记录内容 | 采集格式 |
| --- | --- | --- |
| access.log | HTTP 请求、业务码、耗时以及按需开启的详情 | 18 列，以竖线分隔 |
| server.log | 启动、连接、选举、快照和异常 | 普通文本，异常堆栈可能跨行 |
| data.log | 网关收到的订单回执，节点在 Leader 处理实时下单和撤单时记录结果 | 8 列，以竖线分隔 |

三个文件均输出到控制台，每天或达到 100 MB 时滚动压缩到对应目录的 `archive/<类别>-yyyy-MM-dd-序号.log.gz`。滚动时清理已满 30 天的同类归档。采集器只需监听每个实例的三个活动文件，避免同时采集控制台和归档。旧的日志文件不会自动迁移。

```powershell
Get-Content -LiteralPath logs/gateway/access.log -Tail 30 -Wait
Get-Content -LiteralPath logs/node-0/server.log -Tail 30 -Wait
```

### 日志字段与解析

网关和节点的 HTTP 接口使用固定路径，禁止使用 `@PathVariable` 和路径占位符。查询条件通过 URL 查询参数传递，下单、撤单等命令参数放在请求体中。业务统计和埋点按 HTTP 方法和固定路径聚合。

`access.log` 每行顺序固定如下，无表头。缺失值用 `-` 占位，时间使用 UTC，耗时为微秒。通过 `code` 判断业务结果。节点管理接口默认仅记录摘要。路径取自 `request.getRequestURI()`，不含查询串。未匹配接口的请求也记录实际路径。原有 15 列顺序不变，末尾追加三个长度字段，固定列数的采集器需更新为 18 列。

```text
timestamp|service|event|level|method|path|http|code|elapsedUs|reqTruncated|rspTruncated|req|rsp|requestParam|requestParamTruncated|requestBodyLength|requestParamLength|rspBodyLength
```

`data.log` 每行顺序如下。网关的 sessionId 为 `-`，节点记录 Aeron 会话编号。Follower 的文件可能为空。按订单号和日志位置关联两端事件，统计订单时只选一端。数据日志不承担订单恢复职责，恢复仍依赖快照和集群日志。

```text
timestamp|service|action|sessionId|correlationId|orderId|result|position
```

采集时先按字面量 `|` 分列，保留空列。`req` 和 `rsp` 改为 JSON，先对单列做一次 UTF-8 百分号解码，再解析 JSON。只有 `requestParam` 按 `&` 拆分键值对，再按首个 `=` 分离键和值，最后对值执行一次 UTF-8 百分号解码。原始竖线、百分号、加号、回车和换行分别为 `%7C`、`%25`、`%2B`、`%0D` 和 `%0A`。禁止先解码整行。旧的 JSONL 采集配置需切换到分隔符解析。

三个长度字段记录脱敏、日志转义和折叠前的原始字节数。与旧版相比，列顺序不变，长度统计口径已改变。

| 字段 | 计数范围 |
| --- | --- |
| requestBodyLength | Servlet 实际读入的请求正文 |
| requestParamLength | 原始 URL 查询串的 UTF-8 字节数，不含 `?`，保留百分号编码和重复键 |
| rspBodyLength | Servlet 实际写出的响应正文，重置响应时重新计数 |

例如 `{"name":"A|B"}` 写入日志时变为 `{"name":"A%7CB"}`，长度仍为 14。未采集为 -1，已采集但内容为空为 0。正文超过缓存上限时继续累计字节数，日志列折叠为 `-`。未超限时再按脱敏和转义后的输出字节数限长。无效 JSON 或非法查询编码隐藏内容，保留原始长度。Jackson 解析失败时，server.log 以 ERROR 级别记录请求或响应方向、异常类型、字节位置、缓存长度、原始长度、异常原文及堆栈。缓存前缀截断造成的提前结束不报错。异常消息可能含有未经脱敏的输入片段，请限制 server.log 和控制台日志的访问权限。鉴权提前拒绝时不会主动读取剩余正文。上述数字不含 HTTP 头和分块传输标记。

### 请求与响应详情

在 `config/application-gateway.yaml` 修改后重启网关。

```yaml
trading:
  access-log:
    request-enabled: true
    request-max-bytes: 2048
    request-allowlist: ["/cluster/status", "/orders", "/orders/cancel", "/cluster/snapshot/auto"]
    response-enabled: true
    response-max-bytes: 2048
    response-allowlist: ["/orders", "/orders/cancel", "/cluster/snapshot/auto", "/cluster/status"]
```

请求体 `req` 和 URL 查询参数 `requestParam` 共用 `request-enabled`、`request-allowlist` 和 `request-max-bytes`。网关默认开启，节点默认关闭。命中路径的 URL 参数保留重复键和原有顺序。例如 `?orderId=77&orderId=88&token=abc` 默认记录 `orderId=77&orderId=88&token=******`。每列分别限制为 2048 字节，超限只省略该列并标记对应的 Truncated 字段。

请求体和响应体的开关、路径名单和上限相互独立。仅按路径精确匹配，名单缺失或为空时关闭对应详情。每列限制转义后的 UTF-8 字节数，超限时整列替换为 `-`，对应的 Truncated 列为 true。HTTP 响应不受影响。

在 `config/application.yaml` 中用 `trading.access-log.mask-mode` 为请求体、响应体和 URL 查询参数选择同一种脱敏方式。默认 `REMOVE` 保留字段名，值固定为 `******`。`PARTIAL` 保留首尾各两个 Unicode 字符，中间固定为六个星号，如 `13******78`。不超过四个字符的值及对象、数组、布尔值、null 统一替换为六个星号。PARTIAL 也会暴露凭证的首尾字符，含凭证的环境建议使用 REMOVE。未命中的字段会按原样记录。

JSON 正文和 URL 参数都在字段名解码后按 [SENSITIVE_KEYS](autoconfigure/src/main/java/com/example/aeron/spring/autoconfigure/framework/JsonLogBody.java) 做忽略大小写的全名匹配。清单包括 token、password、passwd、secret、authorization、cookie、signature、sign、phone、mobile、email，以及 apiKey、sessionId、adminToken、orderToken、accessToken、refreshToken 的连写、下划线和短横线写法。新增敏感字段须显式加入清单。例如 token 会被脱敏，tokenCount 保留原值。开启日志详情前应检查接口字段是否齐全。

标准响应先用 Jackson 读取首字段整数 `code`，再沿用同一解析器从 `data` 开始脱敏。日志保留完整响应结构。请求和数组从根节点处理。响应字段顺序不标准时仍会保护外层敏感字段。如果开启正文详情且 `code` 不在首位，额外使用 Jackson 查找顶层业务码，避免跳过前面的敏感值。关闭响应详情或正文超限时只提取业务码。

网关和节点通过同步 Servlet 字节流采集未压缩的 UTF-8 JSON 对象或数组。记录顶层整数 code 时只检查响应前缀（详情关闭时最多 256 字节，开启时取 256 与详情上限中的较大值），未找到时写 `-`。不支持通过 getReader、getWriter 或异步流采集正文。

网关和节点的访问日志统一使用 INFO，包括集群状态轮询和失败请求。通过 HTTP 状态和业务码筛选异常，设置 `logging.level.access=OFF` 可关闭访问日志。交易数据日志独立使用 `logging.level.data`。压测时可单独关闭逐笔数据日志，评估文件和控制台输出开销。

## 使用范围

目前实现订单接收、去重和持久化恢复。尚未实现撮合、风控或外部成交回报。订单常驻内存，Archive 持续增长，未自动清理。上线前需验证跨机网络分区、实际磁盘断电恢复、日志保留和备份恢复、磁盘容量告警、延时分位数、长期负载与滚动升级。不要直接删除录制文件或跨版本复用状态目录。
