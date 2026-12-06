# 邦流水线计数 → ERP 对接说明

App 里「设置」填三项，就能把计数写进 ERP。

## 一、上传接收脚本

把 `count-api.php` 上传到 `/tube/` 目录（和 `admin.php` 同级），访问地址：

```
https://cjianbang.xyz/tube/count-api.php
```

## 二、改脚本顶部的配置

```php
const BANG_TOKEN = 'bang-2026-change-me';   // 密钥，改成你自己的，和 App 里一致
const DB_HOST = '127.0.0.1';
const DB_NAME = 'sqlwwwyoshopcn';           // 和 tube 站同一个库
const DB_USER = 'wwwyoshopcn';
const DB_PASS = '数据库密码';
```

脚本会自动建两张新表，**不会动你现有的表**：

| 表名 | 用途 |
| --- | --- |
| `bang_count_latest` | 每台机器一行，存「当前这一批」的数量 |
| `bang_count_log` | 每次上报一条明细，`delta` 是增量 |

## 三、App 里填

| 字段 | 填什么 |
| --- | --- |
| 接收地址 | `https://cjianbang.xyz/tube/count-api.php` |
| 机器编号 | 你 ERP 里这台机器的编号，比如 `M01`（要和 machines 表里的编号一致） |
| 密钥 | 脚本里的 `BANG_TOKEN` |

填完点「测试连接」，显示「连接成功」就通了。

## 四、在 ERP 机器页显示

机器编辑页（`admin.php?view=machines&edit=1`）里，加几行：

```php
$st = $pdo->prepare("SELECT count, updated_at FROM bang_count_latest WHERE machine = ?");
$st->execute([$machineCode]);
$row = $st->fetch(PDO::FETCH_ASSOC) ?: ['count' => 0, 'updated_at' => '—'];
echo "当前批次：" . (int)$row['count'] . "（更新于 " . $row['updated_at'] . "）";
```

想显示今天累计：

```php
$st = $pdo->prepare("SELECT COALESCE(SUM(delta),0) FROM bang_count_log WHERE machine = ? AND created_at >= CURDATE()");
$st->execute([$machineCode]);
echo "今日累计：" . (int)$st->fetchColumn();
```

## 五、取数接口（也可以让 ERP 用 AJAX 拉）

```
GET /tube/count-api.php?machine=M01&today=1
→ {"ok":true,"machine":"M01","count":128,"today":342,"session":"ab12cd34","updated_at":"2026-12-06 09:12:33"}

GET /tube/count-api.php?list=1
→ 所有机器的最新状态
```

## 六、App 上报的数据格式

```json
{
  "machine": "M01",
  "count": 128,
  "delta": 5,
  "session": "ab12cd34",
  "ts": 1764989553,
  "app": "linecount",
  "ver": "1.1.0"
}
```

- `count` 是当前批次累计，ERP 以它为准覆盖，重复上报不会算错
- `delta` 是本次增量，用于累加历史总量
- `session` 每次点「清零」会换一个新值，代表新一批
- 请求头带 `X-Bang-Token`

## 七、断网怎么办

App 会把没发出去的报文存在本机（最多 300 条），联网后自动按顺序补发，
界面顶部会显示「待补发 N 条」。计数本身完全离线，不受网络影响。
