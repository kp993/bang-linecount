<?php
/**
 * 邦流水线计数 —— ERP 接收脚本
 *
 * 部署：上传到 /tube/count-api.php（与 admin.php 同一目录）
 * 地址：https://cjianbang.xyz/tube/count-api.php
 *
 * App 端「设置」里填：
 *   接收地址 = 上面的地址
 *   机器编号 = 你在 ERP 里给这台机器起的编号（如 M01）
 *   密钥     = 下面 BANG_TOKEN 里填的那串
 *
 * 写库说明（两张表，自动创建，不会动你现有表）：
 *   bang_count_latest  每台机器一行，存「当前这一批」的计数
 *   bang_count_log     每次上报一条明细，delta 是增量
 *   → 当前批次数量：SELECT count FROM bang_count_latest WHERE machine='M01'
 *   → 历史累计：    SELECT SUM(delta) FROM bang_count_log WHERE machine='M01'
 *   → 今天累计：    SELECT SUM(delta) FROM bang_count_log WHERE machine='M01' AND created_at>=CURDATE()
 *
 * 在 ERP 机器页里显示，加几行就够：
 *   $st = $pdo->prepare("SELECT count, updated_at FROM bang_count_latest WHERE machine=?");
 *   $st->execute([$machineCode]);
 *   $row = $st->fetch(PDO::FETCH_ASSOC);
 */

declare(strict_types=1);

// ====================== 改这里 ======================
const BANG_TOKEN = 'bang-2026-change-me';   // 与 App 里填的密钥保持一致，务必改掉
const DB_HOST = '127.0.0.1';
const DB_NAME = 'sqlwwwyoshopcn';           // 与 tube 站同一个库
const DB_USER = 'wwwyoshopcn';
const DB_PASS = '这里填数据库密码';
// ====================================================

header('Content-Type: application/json; charset=utf-8');
header('Cache-Control: no-store');

function out(int $code, array $data): void
{
    http_response_code($code);
    echo json_encode($data, JSON_UNESCAPED_UNICODE);
    exit;
}

function db(): PDO
{
    static $pdo = null;
    if ($pdo instanceof PDO) {
        return $pdo;
    }
    try {
        $pdo = new PDO(
            'mysql:host=' . DB_HOST . ';dbname=' . DB_NAME . ';charset=utf8mb4',
            DB_USER,
            DB_PASS,
            [
                PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
                PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
            ]
        );
        $pdo->exec("CREATE TABLE IF NOT EXISTS `bang_count_latest` (
            `machine`    VARCHAR(64) NOT NULL,
            `count`      INT NOT NULL DEFAULT 0,
            `session`    VARCHAR(32) NOT NULL DEFAULT '',
            `updated_at` DATETIME NOT NULL,
            PRIMARY KEY (`machine`)
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        $pdo->exec("CREATE TABLE IF NOT EXISTS `bang_count_log` (
            `id`         BIGINT AUTO_INCREMENT PRIMARY KEY,
            `machine`    VARCHAR(64) NOT NULL,
            `session`    VARCHAR(32) NOT NULL DEFAULT '',
            `count`      INT NOT NULL,
            `delta`      INT NOT NULL,
            `created_at` DATETIME NOT NULL,
            KEY `idx_machine_time` (`machine`, `created_at`)
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        return $pdo;
    } catch (Throwable $e) {
        out(500, ['ok' => false, 'err' => 'db', 'msg' => $e->getMessage()]);
    }
}

$method = $_SERVER['REQUEST_METHOD'] ?? 'GET';

// ---------------- 读：给 ERP 页面用 ----------------
if ($method === 'GET') {
    $machine = trim((string)($_GET['machine'] ?? ''));
    $pdo = db();

    if (isset($_GET['list'])) {
        $rows = $pdo->query("SELECT machine, count, updated_at FROM bang_count_latest ORDER BY updated_at DESC")->fetchAll();
        out(200, ['ok' => true, 'items' => $rows]);
    }
    if ($machine === '') {
        out(400, ['ok' => false, 'err' => 'machine_required']);
    }

    $st = $pdo->prepare("SELECT machine, count, session, updated_at FROM bang_count_latest WHERE machine = ?");
    $st->execute([$machine]);
    $row = $st->fetch();

    $today = 0;
    if (isset($_GET['today'])) {
        $st2 = $pdo->prepare("SELECT COALESCE(SUM(delta),0) AS s FROM bang_count_log WHERE machine = ? AND created_at >= CURDATE()");
        $st2->execute([$machine]);
        $today = (int)($st2->fetch()['s'] ?? 0);
    }

    out(200, [
        'ok' => true,
        'machine' => $machine,
        'count' => (int)($row['count'] ?? 0),
        'today' => $today,
        'session' => (string)($row['session'] ?? ''),
        'updated_at' => (string)($row['updated_at'] ?? ''),
    ]);
}

// ---------------- 写：App 上报 ----------------
if ($method !== 'POST') {
    out(405, ['ok' => false, 'err' => 'method']);
}

$token = $_SERVER['HTTP_X_BANG_TOKEN'] ?? '';
if (!hash_equals(BANG_TOKEN, (string)$token)) {
    out(401, ['ok' => false, 'err' => 'token']);
}

$raw = file_get_contents('php://input');
$d = json_decode((string)$raw, true);
if (!is_array($d)) {
    out(400, ['ok' => false, 'err' => 'json']);
}

$machine = trim((string)($d['machine'] ?? ''));
if ($machine === '' || strlen($machine) > 64) {
    out(400, ['ok' => false, 'err' => 'machine']);
}

// 探活：不写库
if (!empty($d['probe'])) {
    out(200, ['ok' => true, 'probe' => true, 'machine' => $machine]);
}

$count = max(0, (int)($d['count'] ?? 0));
$delta = (int)($d['delta'] ?? 0);
$session = substr((string)($d['session'] ?? ''), 0, 32);
$pdo = db();

try {
    $pdo->beginTransaction();

    $st = $pdo->prepare("INSERT INTO `bang_count_latest` (`machine`,`count`,`session`,`updated_at`)
        VALUES (?,?,?,NOW())
        ON DUPLICATE KEY UPDATE `count`=VALUES(`count`), `session`=VALUES(`session`), `updated_at`=NOW()");
    $st->execute([$machine, $count, $session]);

    if ($delta !== 0) {
        $st2 = $pdo->prepare("INSERT INTO `bang_count_log` (`machine`,`session`,`count`,`delta`,`created_at`)
            VALUES (?,?,?,?,NOW())");
        $st2->execute([$machine, $session, $count, $delta]);
    }

    $pdo->commit();
} catch (Throwable $e) {
    if ($pdo->inTransaction()) {
        $pdo->rollBack();
    }
    out(500, ['ok' => false, 'err' => 'save', 'msg' => $e->getMessage()]);
}

out(200, ['ok' => true, 'machine' => $machine, 'count' => $count]);
