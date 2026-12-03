const express = require('express');
const mysql = require('mysql2/promise');
const crypto = require('crypto');
const path = require('path');
const { createNftRouter } = require('./nft');

const app = express();
app.use(express.json({ limit: '27mb' }));

const ADMIN_SECRET = process.env.ADMIN_SECRET || '';
let pool;

async function initDb() {
    if (process.env.DATABASE_URL) {
        pool = mysql.createPool({
            uri: process.env.DATABASE_URL,
            ssl: { rejectUnauthorized: false },
            waitForConnections: true,
            connectionLimit: 5
        });
    } else {
        pool = mysql.createPool({
            host: process.env.DB_HOST,
            user: process.env.DB_USER || 'avnadmin',
            password: process.env.DB_PASSWORD,
            database: process.env.DB_NAME || 'defaultdb',
            port: Number(process.env.DB_PORT || 21198),
            ssl: { rejectUnauthorized: false },
            waitForConnections: true,
            connectionLimit: 5
        });
    }

    await pool.query(`
        CREATE TABLE IF NOT EXISTS spher_users (
            user_id BIGINT PRIMARY KEY,
            badge VARCHAR(50) DEFAULT NULL,
            custom_status VARCHAR(100) DEFAULT NULL
        )
    `);

    await pool.query(`
        CREATE TABLE IF NOT EXISTS spher_nft_collections (
            id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
            name VARCHAR(100) NOT NULL,
            description TEXT,
            creator_name VARCHAR(120) NOT NULL,
            total_supply INT UNSIGNED NOT NULL,
            rarity VARCHAR(40) NOT NULL,
            release_date DATE NOT NULL,
            image_data LONGTEXT,
            image_mime VARCHAR(80),
            animation_data LONGTEXT,
            animation_mime VARCHAR(80),
            marketplace_enabled TINYINT(1) NOT NULL DEFAULT 0,
            price_stars BIGINT UNSIGNED DEFAULT NULL,
            created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
        ) ENGINE=InnoDB
    `);
    await pool.query(`
        CREATE TABLE IF NOT EXISTS spher_nft_instances (
            id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
            collection_id BIGINT UNSIGNED NOT NULL,
            serial_number INT UNSIGNED NOT NULL,
            owner_user_id BIGINT DEFAULT NULL,
            status ENUM('unassigned','listed','owned') NOT NULL DEFAULT 'unassigned',
            created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
            UNIQUE KEY uq_spher_nft_serial (collection_id, serial_number),
            KEY idx_spher_nft_owner (owner_user_id),
            CONSTRAINT fk_spher_nft_collection FOREIGN KEY (collection_id)
                REFERENCES spher_nft_collections(id) ON DELETE CASCADE
        ) ENGINE=InnoDB
    `);
    await pool.query(`
        CREATE TABLE IF NOT EXISTS spher_nft_history (
            id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
            instance_id BIGINT UNSIGNED NOT NULL,
            action VARCHAR(32) NOT NULL,
            from_user_id BIGINT DEFAULT NULL,
            to_user_id BIGINT DEFAULT NULL,
            actor VARCHAR(80) NOT NULL DEFAULT 'system',
            created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
            KEY idx_spher_nft_history_instance (instance_id),
            CONSTRAINT fk_spher_nft_history_instance FOREIGN KEY (instance_id)
                REFERENCES spher_nft_instances(id) ON DELETE CASCADE
        ) ENGINE=InnoDB
    `);

    console.log("Spher user and NFT tables are ready.");
}

function isAdmin(req) {
    if (!ADMIN_SECRET) return false;
    const supplied = req.get('x-admin-secret') || '';
    const expected = Buffer.from(ADMIN_SECRET);
    const actual = Buffer.from(supplied);
    return actual.length === expected.length && crypto.timingSafeEqual(actual, expected);
}

app.get('/', (req, res) => {
    res.send('Spher Backend работает. Панель управления: /admin');
});

app.get('/admin', (req, res) => {
    res.set('Cache-Control', 'no-store');
    res.type('html').send(`<!doctype html>
<html lang="ru">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="robots" content="noindex,nofollow">
<title>Панель управления</title>
<style>
:root{color-scheme:dark;font-family:Inter,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif}
*{box-sizing:border-box}body{margin:0;min-height:100vh;background:#0b1020;color:#eef2ff;display:grid;place-items:center;padding:22px}
main{width:min(100%,480px);background:#151d32;border:1px solid #293653;border-radius:22px;padding:26px;box-shadow:0 24px 70px #0007}
h1{font-size:23px;margin:0 0 7px}p{color:#9eacc8;line-height:1.5;margin:0 0 22px}a{color:#8db9ff}
label{display:block;font-size:13px;color:#bac6df;margin:16px 0 7px}
input,select{width:100%;padding:13px 14px;border-radius:11px;border:1px solid #344360;background:#0d1426;color:#fff;font-size:15px;outline:none}
input:focus,select:focus{border-color:#69a8ff}
button{width:100%;padding:14px;border:0;border-radius:11px;background:#367cf6;color:white;font-weight:700;font-size:15px;margin-top:22px;cursor:pointer}
button:disabled{opacity:.6;cursor:wait}#message{min-height:22px;margin:14px 0 0;font-size:14px}.hint{font-size:12px;color:#8292b3;margin-top:7px}
</style>
</head>
<body>
<main>
<h1>Панель управления</h1>
<p>Управление статусом и значком профиля Spher.</p>\n<p><a href="/admin/nft">✨ Открыть NFT Studio — коллекции, выпуск и история владельцев</a></p>
<label for="secret">Ключ администратора</label>
<input id="secret" type="password" autocomplete="current-password" placeholder="Введи ключ из настроек сервера">
<label for="userId">ID пользователя</label>
<input id="userId" inputmode="numeric" placeholder="Например, 123456789">
<label for="badge">Значок профиля</label>
<select id="badge">
<option value="">Без значка</option>
<option value="crown">👑 Корона</option>
<option value="durov">☑️ Галочка</option>
<option value="major">💎 Мажор</option>
</select>
<label for="statusPreset">Статус профиля</label>
<select id="statusPreset">
<option value="">Без особого статуса</option>
<option value="Поддержка">🛟 Поддержка</option>
<option value="custom">Свой текст…</option>
</select>
<div id="customWrap" hidden>
<label for="customStatus">Текст статуса</label>
<input id="customStatus" maxlength="100" placeholder="Например: Команда Spher">
</div>
<div class="hint">Особый статус отображается вместо обычного текста «в сети» / времени последнего посещения в профиле.</div>
<button id="save" type="button">Сохранить изменения</button>
<div id="message" role="status" aria-live="polite"></div>
</main>
<script>
const $ = id => document.getElementById(id);
$('statusPreset').addEventListener('change', () => {
  $('customWrap').hidden = $('statusPreset').value !== 'custom';
});
$('save').addEventListener('click', async () => {
  const message = $('message');
  const userId = $('userId').value.trim();
  const secret = $('secret').value;
  const preset = $('statusPreset').value;
  const customStatus = preset === 'custom' ? $('customStatus').value.trim() : preset;
  if (!/^\\d{1,20}$/.test(userId)) {
    message.style.color = '#ff8585'; message.textContent = 'Укажи корректный числовой ID пользователя.'; return;
  }
  if (!secret) {
    message.style.color = '#ff8585'; message.textContent = 'Введи ключ администратора.'; return;
  }
  if (preset === 'custom' && !customStatus) {
    message.style.color = '#ff8585'; message.textContent = 'Введи текст статуса.'; return;
  }
  $('save').disabled = true;
  message.style.color = '#b6c4df'; message.textContent = 'Сохранение…';
  try {
    const response = await fetch('/api/admin/set', {
      method: 'POST',
      headers: {'Content-Type':'application/json','X-Admin-Secret':secret},
      body: JSON.stringify({
        user_id: userId,
        badge: $('badge').value || null,
        custom_status: customStatus || null
      })
    });
    const data = await response.json();
    if (!response.ok || !data.success) throw new Error(data.error || 'Не удалось сохранить');
    message.style.color = '#6ee7a0';
    message.textContent = 'Изменения сохранены.';
  } catch (error) {
    message.style.color = '#ff8585';
    message.textContent = error.message === 'Failed to fetch' ? 'Ошибка соединения с сервером.' : error.message;
  } finally {
    $('save').disabled = false;
  }
});
</script>
</body>
</html>`);
});


app.get('/admin/nft', (req, res) => {
    res.set('Cache-Control', 'no-store');
    res.sendFile(path.join(__dirname, 'nft-admin.html'));
});

app.use('/api/nft', createNftRouter({
    getPool: () => pool,
    adminSecret: ADMIN_SECRET
}));

app.get('/api/user/:id', async (req, res) => {
    if (!/^\\d{1,20}$/.test(req.params.id)) {
        return res.status(400).json({ error: 'Invalid user ID' });
    }
    try {
        const [rows] = await pool.query(
            'SELECT badge, custom_status FROM spher_users WHERE user_id = ?',
            [req.params.id]
        );
        res.json(rows[0] || { badge: null, custom_status: null });
    } catch (err) {
        console.error('User data lookup failed:', err.message);
        res.status(500).json({ error: 'Database error' });
    }
});

app.post('/api/admin/set', async (req, res) => {
    if (!ADMIN_SECRET) {
        return res.status(503).json({ error: 'Admin access is not configured on the server' });
    }
    if (!isAdmin(req)) {
        return res.status(403).json({ error: 'Неверный ключ администратора' });
    }

    const { user_id, badge = null, custom_status = null } = req.body || {};
    if (typeof user_id !== 'string' && typeof user_id !== 'number') {
        return res.status(400).json({ error: 'Укажи ID пользователя' });
    }
    const normalizedId = String(user_id);
    if (!/^\\d{1,20}$/.test(normalizedId)) {
        return res.status(400).json({ error: 'Некорректный ID пользователя' });
    }
    if (badge !== null && !['crown', 'durov', 'major'].includes(badge)) {
        return res.status(400).json({ error: 'Недопустимый значок' });
    }
    if (custom_status !== null && (typeof custom_status !== 'string' || custom_status.length > 100)) {
        return res.status(400).json({ error: 'Статус должен содержать не более 100 символов' });
    }

    try {
        await pool.query(
            `INSERT INTO spher_users (user_id, badge, custom_status)
             VALUES (?, ?, ?)
             ON DUPLICATE KEY UPDATE badge = VALUES(badge), custom_status = VALUES(custom_status)`,
            [normalizedId, badge, custom_status]
        );
        res.json({ success: true });
    } catch (err) {
        console.error('Admin update failed:', err.message);
        res.status(500).json({ error: 'Database error' });
    }
});

const PORT = Number(process.env.PORT || 3000);
initDb().then(() => {
    app.listen(PORT, () => console.log(`Spher Backend is running on port ${PORT}`));
}).catch(err => {
    console.error('Database initialization failed:', err);
    process.exit(1);
});
