# Aeron 订单引擎改造清单

[项目清单](PROJECT_CHECKLIST.md) · [运行与验收](README.md)

按照编号推进。官方参考位于同级 aeron 工程，行为以项目依赖 1.49.0 为准。先复现故障，再调整实现。复用官方测试场景，项目测试用 Spock。源码审查、单测、三节点演练分别记录，未实际验证的项目保持未勾选。

## 1. P0 客户端故障恢复

- [x] 对照 AeronCluster.onNewLeader 和 trackIngressPublicationResult，审查原超时路径。旧版 TradingClient.drive 在单笔超时后返回，导致整个会话的请求被清空。
- [x] ClientIngressSpec 单笔超时测试。A 超时，B 已发送，C 排队，A 的迟到回执不能影响 B、C。验证并发提交时截止时间乱序、在途额度释放和调用方已超时的情况。
- [x] 将请求超时与连接失效分开。单笔超时保留会话，已发送的请求标记结果未知，不自动重发。已验证连续三批超时后释放全部在途额度。
- [ ] 单独演练会话仍存活但回执持续丢失时的健康告警和恢复上限。
- [x] 验证选主期间持续 pollEgress，区分原生切换与会话失效后重建。核对 keepalive、连接和请求超时，覆盖新 Leader 事件和回执同轮到达。
- [x] 隔离三节点演练运行 .\run.ps1 -Failover，并发下单期间连续两轮停止原 Leader，核对会话 ID、重连次数、幂等和最终账本。每轮重启原节点后等待三节点快照。
- [ ] 模拟原 Leader 进程仍运行的网络分区并恢复网络，核对会话和最终账本。

参考 [AeronClusterTest](../aeron/aeron-cluster/src/test/java/io/aeron/cluster/client/AeronClusterTest.java) 与 [ClusterSessionReliabilityTest](../aeron/aeron-system-tests/src/test/java/io/aeron/cluster/ClusterSessionReliabilityTest.java)。

## 2. P0 背压和流控

- [x] 区分 BACK_PRESSURED、ADMIN_ACTION、NOT_CONNECTED、CLOSED、MAX_POSITION_EXCEEDED。核对 AeronCluster 会话状态，避免把旧 Publication 关闭直接等同于会话失效。
- [x] 连续 100 次背压后发送成功，验证帧内容、编号、编码次数、队列上限、取消与乱序回执。
- [ ] 在真实传输层持续背压期间触发选举并检查轮询进度。
- [ ] 测试慢 Gateway、回执丢失和订单重试。观察其他客户端的 P99、P999、队列深度、在途数、背压及回执失败次数，评估服务端 32 次重试上限。

参考 [BasicAuctionClusterClient](../aeron/aeron-samples/src/main/java/io/aeron/samples/cluster/tutorial/BasicAuctionClusterClient.java) 与现有 ClientIngressSpec。

## 3. P0 节点监控与滚动发布

- [ ] 通过 ClusterCounters.find 按集群 ID 和类型读取角色、共识状态、选举状态、提交位置、选举及快照计数。处理重启后计数器重新分配、重置和不可用。历史快照及录制信息继续查 RecordingLog。
- [ ] 区分提交、追加和业务消费进度。验证稳定时长、唯一 Leader、选举结束和副本追赶条件。状态缺失或追赶未完成时阻止继续停机。
- [ ] 演练落后多个任期、追赶中再次选举、旧快照节点在日志清理后重新加入。记录允许继续发布的判断依据。

参考 [ClusterCounters](../aeron/aeron-cluster/src/main/java/io/aeron/cluster/service/ClusterCounters.java)、[ClusterToolTest](../aeron/aeron-system-tests/src/test/java/io/aeron/cluster/ClusterToolTest.java) 和 [ClusterTest](../aeron/aeron-system-tests/src/test/java/io/aeron/cluster/ClusterTest.java)。

## 4. P1 快照控制与完成确认

- [ ] 对比手动快照使用 sendAdminRequestToTakeASnapshot 和现有 SBE 指令。验证授权拒绝、onAdminResponse 关联、忙碌与超时。保留历史命令重放能力。
- [ ] 自动快照继续由集群定时器驱动。覆盖无网关、只改间隔、禁用再启用、重放过期定时器和快照时 Leader 退出。
- [ ] 区分请求受理、业务写完、节点快照完成。用快照计数与 RecordingLog 配对验证结果，检查写入失败后能否重试。

参考 [ClusterTimerTest](../aeron/aeron-cluster/src/test/java/io/aeron/cluster/ClusterTimerTest.java)、ClusterToolTest 和 ClusterTest 中的管理请求与快照故障测试。

## 5. P1 Archive 与业务快照完整性

- [ ] 验证历史无校验录制兼容性、坏帧、缺尾帧、帧乱序、最新快照标记无效、磁盘空间不足。分别记录检测点、启动结果和人工恢复步骤。
- [ ] 在隔离目录交叉测试 Archive 录制与重放校验开关、业务快照 CRC32C 开关，共四组。固定数据量、负载、预热和硬件，记录吞吐、P99、P999、CPU、快照和恢复时间。
- [ ] 根据结果决定是否开启 Archive 校验，记录升级与回退方案。验证前保持现有快照格式和 CRC32C。

参考 [RecordingWriterTest](../aeron/aeron-archive/src/test/java/io/aeron/archive/RecordingWriterTest.java) 和 [ReplaySessionTest](../aeron/aeron-archive/src/test/java/io/aeron/archive/ReplaySessionTest.java)。

## 每阶段验收

- [ ] 记录变更范围、官方参考版本、复现方式、预期和实际结果，执行 mvn -o -B -ntp clean verify。
- [ ] 涉及集群、HTTP 或恢复时执行 .\run.ps1 -Smoke。补充本阶段专有故障场景，注明未覆盖项。
- [ ] 更新 PROJECT_CHECKLIST.md，保留兼容性和回退说明。
