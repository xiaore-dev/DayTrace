# 跨平台黄金夹具

这些文件使用合成应用标识和标题，不含用户采集数据。JSONL 是 schema 1 输入；`expected.json` 给出跨实现应一致的规范结果。字段省略了展示格式，只保留业务层必须一致的状态、区间、统计、归属和诊断。

| 输入 | 覆盖规则 | 已核对结果 |
| --- | --- | --- |
| `active-idle.jsonl` | 直接基线、窗口归属、ACTIVE→IDLE、左闭右开、应用统计 | v0.0.4 Python Replay/Session/Statistics：ACTIVE 400 ms，IDLE 600 ms，总覆盖 1000 ms。 |
| `locked-after-resume.jsonl` | 睡眠优先于锁屏；唤醒后仍锁屏 | Python：SUSPENDED 400 ms，LOCKED 600 ms，总覆盖 1000 ms。 |
| `window-ttl.jsonl` | 窗口 90 秒 TTL 精确截止 | Python：ACTIVE 90000 ms，TTL 截止后 UNKNOWN 1 ms。 |
| `sequence-gap.jsonl` | 缺序号、UNKNOWN 缺口及重新确认 | Python：缺口 [0,600)，各维重新确认到 603 ms 后恢复 ACTIVE；UNKNOWN 合计 603 ms。 |
| `wall-clock-anomaly.jsonl` | observed_at 与 elapsed_ms 漂移超过 1000 ms | Python：出现 `wall_clock_anomaly`，后续区间携带质量标记；elapsed 轴仍用于时长。 |
| `legacy-only.jsonl` | schema_version 缺失的历史四字段格式 | Python：仅 `legacy_record` 诊断；0 run、0 覆盖，不虚构时间线。 |
| `same-millisecond-final.jsonl` | 同毫秒多个标题变化，应用统计合并、Session 保留最终归属边界 | Python：只输出 First/Final 两个端态区间，中间标题不形成零时长区间。 |
| `multiple-runs.jsonl` | 每 run 独立轴、运行间空档不计覆盖、应用时长平手排序 | Python：总覆盖 40 ms，A-app 在 Z-app 前，运行间的 980 ms 不计入。 |
| `unbounded-gap.jsonl` | 缺少起点与残缺尾行导致两端无界缺口 | Python：只量化 30–45 ms 的 UNKNOWN；前缀和尾部均作为不可量化缺口保留。 |
| `zero-duration-run.jsonl` | 正常 run 起止同毫秒、零统计分母 | Python：run_count=1、coverage=0、无正时长 Session、比例为 n/a。 |
| `android-foreground-idle-unknown.jsonl` | 前台包已知、sleep/screen 已确认，但 idle 未观测 | v0.0.4 原分类严格输出 UNKNOWN 10000 ms、无 ACTIVE 应用归属，显式展示 Android 能力缺口的产品影响。 |
| `android-sleep-unknown.jsonl` | 前台包、idle、screen 已知，但 Sleep 未观测 | Sleep 是分类最高优先级；v0.0.4 原分类输出 UNKNOWN 10000 ms，说明单靠补 idle 仍不足以获得分类。 |
| `android-backfill-rejected.jsonl` | 查询到的旧 Android 事件早于 schema 1 run elapsed 起点 | v0.0.4 拒绝 elapsed 回退并保留有界 data_gap；说明历史补录不能直接追加进新 run。 |

验证命令（项目根目录）：

```sh
daytrace replay --input docs/cross-platform/fixtures/active-idle.jsonl --sessions
daytrace replay --input docs/cross-platform/fixtures/locked-after-resume.jsonl --sessions
daytrace replay --input docs/cross-platform/fixtures/window-ttl.jsonl --sessions
daytrace replay --input docs/cross-platform/fixtures/sequence-gap.jsonl --sessions
daytrace replay --input docs/cross-platform/fixtures/wall-clock-anomaly.jsonl --sessions
daytrace replay --input docs/cross-platform/fixtures/legacy-only.jsonl --sessions
daytrace replay --input docs/cross-platform/fixtures/same-millisecond-final.jsonl --sessions --show-titles
daytrace replay --input docs/cross-platform/fixtures/multiple-runs.jsonl --sessions
daytrace replay --input docs/cross-platform/fixtures/unbounded-gap.jsonl --sessions
daytrace replay --input docs/cross-platform/fixtures/zero-duration-run.jsonl --sessions
daytrace replay --input docs/cross-platform/fixtures/android-foreground-idle-unknown.jsonl --sessions
daytrace replay --input docs/cross-platform/fixtures/android-sleep-unknown.jsonl --sessions
daytrace replay --input docs/cross-platform/fixtures/android-backfill-rejected.jsonl --sessions
```

当前 Python 输出已逐项与 `expected.json` 核对。Kotlin 实现完成后，应使用同一 JSONL，比较 JSON 规范结果而不是本地化 CLI 文本。扩展夹具时固定 run_id、UTC 时间和 sequence；不得放入真实包名、标题或个人文件。
