# 访问日志 JMH 基准

在项目根目录执行。基准工程独立于五个服务模块，直接编译当前的 JsonLogBody、LogFields、MaskMode 和 LogConst。JMH 不进入网关和节点的依赖。

```powershell
.\benchmarks\run.ps1
.\benchmarks\run.ps1 -Filter 'AccessLogBenchmark\.code'
.\benchmarks\run.ps1 -Filter 'AccessLogBenchmark\.mask'
```

首次运行需要 Maven 下载依赖。缓存完整后可加 `-Offline`。脚本每次清理 benchmarks/target，正式结果位于 `target/results.json`。加 `-Smoke` 只检查可运行性，写入 `target/smoke.json`。需要保留历史数据时先复制结果。

## 比较范围

单线程从 UTF-8 字节开始。每档分别为 1,024、10,240、102,400 字节。固定格式的扁平 JSON 包含首字段整数 code、中文 msg、orderId、填充长度的 ASCII note 和末尾单个字符串 token。每轮试验开始前校验样本大小、业务码、脱敏输出和项目的折叠行为。构造样本和这些校验均在计时区外。

| 方法 | 热路径 |
| --- | --- |
| codeStringFull | 解码完整正文，再从开头提取 code |
| codeStringPrefix | 解码前 256 字节，按相同规则提取 code |
| codeJackson | 在前 256 字节上流式读首字段整数，得到同样的字符串 |
| maskString | 解码全量正文，按固定字符串定位 token 并替换成六个星号 |
| maskJackson | Jackson 扫描至 token，按字节位置替换该值，保留其他内容 |
| response2048 | 调用项目的响应缓存和 finish，2,048 字节上限，REMOVE 模式 |

前两组分别比较同一输出。response2048 单独作为当前实现的参考。大于 2 KiB 的样本走超限分支，不生成完整脱敏正文。所有方法都不包含 HTTP、磁盘写入和日志框架开销。

固定字符串方案只覆盖样本形状，未处理字段乱序、转义、重复键或嵌套。不要将它作为通用脱敏器。对于无须排查正文的接口，将路径移出相应的 request-allowlist 或 response-allowlist 即可。未采集的长度字段为 -1。

## 本机测量

Windows，Intel Core i7-14700KF，JDK 25，Jackson Core 3.1.9，JMH 1.37。每组两个独立 JVM，固定堆 512 MiB，各预热 3 轮、测量 5 轮，每轮 400 ms。使用 avgt 和 GC profiler。平均耗时越小越好，B/op 表示每次操作分配的字节数。误差为 JMH 报告的 99.9% 置信区间半宽。未绑核，本机结果不能推断线上尾延迟。

| 方法 | KiB | ns/op | ± ns/op | B/op |
| --- | ---: | ---: | ---: | ---: |
| codeJackson | 1 | 1502.75 | 3871.94 | 720 |
| codeJackson | 10 | 186.63 | 2.3 | 720 |
| codeJackson | 100 | 191.08 | 5.66 | 720 |
| codeStringFull | 1 | 789.41 | 15.87 | 5224 |
| codeStringFull | 10 | 7844.03 | 143.43 | 51304.1 |
| codeStringFull | 100 | 78986.7 | 1875.74 | 512105.4 |
| codeStringPrefix | 1 | 189.54 | 2.35 | 1384 |
| codeStringPrefix | 10 | 190.18 | 3.22 | 1384 |
| codeStringPrefix | 100 | 190.19 | 3.29 | 1384 |
| maskJackson | 1 | 1652.36 | 21.13 | 7848 |
| maskJackson | 10 | 13697.8 | 364.5 | 72360.8 |
| maskJackson | 100 | 137226.77 | 2035.72 | 717482.4 |
| maskString | 1 | 1358.96 | 35.44 | 10320 |
| maskString | 10 | 14404.79 | 153.01 | 102480.3 |
| maskString | 100 | 148872.8 | 2752.66 | 1024082.6 |
| response2048 | 1 | 8153.98 | 141.73 | 21928.1 |
| response2048 | 10 | 380.36 | 7.23 | 2880 |
| response2048 | 100 | 386.7 | 6.96 | 2880 |

首轮 codeJackson 1 KiB 的第一个 JVM 五个测量值约为 8107、3104、2447、235、191 ns/op，第二个 JVM 在 186 至 195 ns/op 之间。上表保留首轮原始汇总。另用三个 JVM 各预热 6 × 500 ms，测量 5 × 400 ms，得到 **187.62 ± 1.07 ns/op，720 B/op**。复测命令在完整基准运行后从项目根目录执行。

```powershell
Push-Location benchmarks
try {
    $cp = "target/classes;$((Get-Content target/bench.cp -Raw).Trim())"
    & "$env:JAVA_HOME/bin/java.exe" -cp $cp org.openjdk.jmh.Main 'AccessLogBenchmark.codeJackson' -p kib=1 -wi 6 -w 500ms -i 5 -r 400ms -f 3 -foe true -prof gc -rf json -rff target/recheck.json
} finally {
    Pop-Location
}
```

## 结论

- 固定首字段的两种前缀方案耗时接近，Jackson 分配约 720 B/op，字符串前缀约 1,384 B/op。100 KiB 全量解码再查找约 79 µs，成本随正文增大。
- 末尾单字段脱敏在 1 KiB 时字符串更快，10 KiB 和 100 KiB 时本次 Jackson 更快。Jackson 在三档中都分配更少。字段数量、字符集和位置变化后需重新测试。
- 当前 2 KiB 上限下，1 KiB 响应执行完整的敏感键匹配、脱敏和日志转义。10 KiB 和 100 KiB 只保留前缀并提取业务码，约 0.38 µs/op。此处为一次性写入，真实的分块次数会影响结果。

## 业务码字节匹配与 Jackson 对比

```powershell
.\benchmarks\run.ps1 -Filter 'AccessLogBenchmark\.code(Bytes|Jackson|StringPrefix)$'
```

同一轮比较从 UTF-8 字节开始、读取范围最多 256 字节并返回字符串 `100400` 的三条路径。codeBytes 直接匹配固定前缀 `{"code":`，只把数字区间转成字符串。codeStringPrefix 先解码整个前缀。codeJackson 用 Jackson 流式解析首个字段。样本构造和返回值校验均在计时区外。

| 方法 | KiB | ns/op | ± ns/op | B/op |
| --- | ---: | ---: | ---: | ---: |
| codeBytes | 1 | 20.93 | 0.21 | 48 |
| codeBytes | 10 | 20.97 | 0.53 | 48 |
| codeBytes | 100 | 20.8 | 0.58 | 48 |
| codeJackson | 1 | 181.37 | 12.52 | 720 |
| codeJackson | 10 | 181.52 | 10.09 | 720 |
| codeJackson | 100 | 200.88 | 18.59 | 720 |
| codeStringPrefix | 1 | 203.88 | 57.32 | 1384 |
| codeStringPrefix | 10 | 223.72 | 142.82 | 1384 |
| codeStringPrefix | 100 | 191.18 | 3.56 | 1384 |

固定格式下，字节匹配耗时约为 Jackson 的 1/9，每次少分配 672 B。三档数据的开头相同，报文总长不决定前缀提取成本。字符串方案前两档波动较大，不据此判断它与 Jackson 的细微差距。

字节匹配仅覆盖首字段无空白、整数后接逗号的响应，不验证完整 JSON。字节匹配和字符串匹配仅作为实验对照。生产实现统一使用 Jackson 读取业务码和脱敏，敏感键按全名匹配。上文 response2048 的历史测量基于改用精确匹配前的实现。本实验未测完整过滤器的吞吐和尾延迟。

## 字符串路径拆分

运行 ` .\benchmarks\run.ps1 -Filter 'AccessLogBenchmark\.part' ` 复现以下 15 组测量。数据规模和 JMH 参数与上表相同。各行独立执行，不能将时间相加作为精确的端到端耗时。

| 方法 | 计时范围 |
| --- | --- |
| partCodeDecoded | 已有 String 上校验 code 前缀、找逗号、截出业务码 |
| partDecode | 对原样本执行 new String(body, UTF_8)，不查找 |
| partDecodeAscii | 只把“参数错误”替换为等字节长度的 12 个 ASCII 字母，再测解码 |
| partTokenIndex | 已有 String 上用 indexOf 查找末尾的 token 键，返回索引 |
| partRebuild | 复用已解码正文和事先确定的 token 边界，只做两段 substring 与替换拼接 |

| 方法 | KiB | ns/op | ± ns/op | B/op |
| --- | ---: | ---: | ---: | ---: |
| partCodeDecoded | 1 | 17.77 | 0.91 | 48 |
| partCodeDecoded | 10 | 18.26 | 0.53 | 48 |
| partCodeDecoded | 100 | 16.68 | 0.37 | 48 |
| partDecode | 1 | 786.81 | 21.23 | 5176 |
| partDecode | 10 | 7808.86 | 165.47 | 51256.1 |
| partDecode | 100 | 79311.78 | 1374.23 | 512057.4 |
| partDecodeAscii | 1 | 80.94 | 2.36 | 1064 |
| partDecodeAscii | 10 | 969.61 | 28.91 | 10280 |
| partDecodeAscii | 100 | 11527.41 | 180.16 | 102440.2 |
| partRebuild | 1 | 366.64 | 9.21 | 5144 |
| partRebuild | 10 | 3369.86 | 95.52 | 51224.1 |
| partRebuild | 100 | 38100.44 | 796.85 | 512024.7 |
| partTokenIndex | 1 | 307.01 | 0.46 | 0 |
| partTokenIndex | 10 | 3109.98 | 14.26 | 0.1 |
| partTokenIndex | 100 | 31126.73 | 143.39 | 0.5 |

100 KiB 的原始样本仅解码就耗时 79.31 µs，分配约 500 KiB。已解码字符串上截取开头的 code 只需要 16.68 ns，分配 48 B。此前 codeStringFull 的耗时主要来自整段解码。等长纯 ASCII 的解码耗时为 11.53 µs。本机 JDK 25 在含中文的样本上从 Latin-1 尝试切换为 UTF-16 存储，并裁剪数组。这些中间数组也计入分配量。

末尾 token 的定位会扫描整个字符串，100 KiB 时耗时 31.13 µs。另一个使用已知位置重建字符串的实验耗时 38.10 µs。若只需要业务码，应优先限制读取范围。项目沿用 Jackson 解析，避免维护两套业务码识别逻辑。

