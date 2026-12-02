const express = require('express');
const mysql = require('mysql2/promise');
const cors = require('cors');

const app = express();
app.use(express.json());
app.use(cors());

// Секретный ключ админа (можешь поменять на свой или задать в Render как ADMIN_SECRET)
const ADMIN_SECRET = process.env.ADMIN_SECRET;

let pool;
async function initDb() {
    try {
        if (process.env.DATABASE_URL) {
            pool = mysql.createPool({
                uri: process.env.DATABASE_URL,
                ssl: { rejectUnauthorized: false }
            });
        } else {
            pool = mysql.createPool({
                host: process.env.DB_HOST || 'mysql-a4e6c33-dlyabiznesaokda-0d90.h.aivencloud.com',
                user: process.env.DB_USER || 'avnadmin',
                password: process.env.DB_PASSWORD,
                database: process.env.DB_NAME || 'defaultdb',
                port: process.env.DB_PORT || 21198,
                ssl: { rejectUnauthorized: false }
            });
        }

        console.log("Connected to Aiven MySQL database!");

        await pool.query(`
            CREATE TABLE IF NOT EXISTS spher_users (
                user_id BIGINT PRIMARY KEY,
                badge VARCHAR(50) DEFAULT NULL,
                custom_status VARCHAR(100) DEFAULT NULL
            );
        `);
        console.log("Table 'spher_users' is ready!");
    } catch (err) {
        console.error("Database initialization error:", err);
    }
}
initDb();

// Проверка работы сервера
app.get('/', (req, res) => {
    res.send('Spher Backend работает! Перейди на /admin для управления значками.');
});

// Визуальная веб-админка прямо по адресу /admin
app.get('/admin', (req, res) => {
    res.send(`
    <!DOCTYPE html>
    <html lang="ru">
    <head>
        <meta charset="UTF-8">
        <meta name="viewport" content="width=device-width, initial-scale=1.0">
        <title>Spher Admin</title>
        <style>
            body { font-family: -apple-system, BlinkMacSystemFont, sans-serif; background: #0f172a; color: #f8fafc; display: flex; justify-content: center; align-items: center; height: 100vh; margin: 0; }
            .card { background: #1e293b; padding: 28px; border-radius: 16px; width: 100%; max-width: 360px; box-shadow: 0 10px 25px rgba(0,0,0,0.4); }
            h2 { margin-top: 0; text-align: center; color: #38bdf8; }
            label { display: block; margin-top: 14px; font-size: 13px; color: #94a3b8; }
            input, select, button { width: 100%; padding: 10px 12px; margin-top: 6px; border-radius: 8px; border: 1px solid #334155; background: #0f172a; color: #fff; box-sizing: border-box; font-size: 14px; }
            button { background: #0284c7; border: none; font-weight: bold; cursor: pointer; margin-top: 20px; transition: 0.2s; }
            button:hover { background: #0369a1; }
            #msg { margin-top: 15px; text-align: center; font-size: 14px; min-height: 20px; }
        </style>
    </head>
    <body>
        <div class="card">
            <h2>👑 Spher Admin</h2>
            <label>Пароль админа</label>
            <input type="password" id="secret" placeholder="Введи секретный ключ" autocomplete="new-password">
            
            <label>ID пользователя (число)</label>
            <input type="number" id="userId" placeholder="Например: 1" value="1">
            
            <label>Значок (Badge)</label>
            <select id="badge">
                <option value="crown">👑 Корона (crown)</option>
                <option value="durov">☑️ Галочка (durov)</option>
                <option value="major">💎 Мажор (major)</option>
                <option value="">❌ Без значка</option>
            </select>
            
            <label>Кастомный статус</label>
            <input type="text" id="status" placeholder="Например: Поддержка" value="Поддержка">
            
            <button onclick="saveData()">Выдать значок</button>
            <div id="msg"></div>
        </div>

        <script>
            async function saveData() {
                const msg = document.getElementById('msg');
                msg.style.color = '#94a3b8';
                msg.innerText = 'Сохранение...';
                
                const payload = {
                    secret: document.getElementById('secret').value,
                    user_id: document.getElementById('userId').value,
                    badge: document.getElementById('badge').value || null,
                    custom_status: document.getElementById('status').value || null
                };

                try {
                    const res = await fetch('/api/admin/set', {
                        method: 'POST',
                        headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify(payload)
                    });
                    const data = await res.json();
                    if (res.ok && data.success) {
                        msg.style.color = '#4ade80';
                        msg.innerText = '✅ Успешно сохранено в Aiven!';
                    } else {
                        msg.style.color = '#f87171';
                        msg.innerText = '❌ Ошибка: ' + (data.error || 'Неизвестно');
                    }
                } catch (e) {
                    msg.style.color = '#f87171';
                    msg.innerText = '❌ Ошибка сети';
                }
            }
        </script>
    </body>
    </html>
    `);
});

// Эндпоинт для получения значка и статуса пользователя
app.get('/api/user/:id', async (req, res) => {
    try {
        const userId = req.params.id;
        const [rows] = await pool.query('SELECT badge, custom_status FROM spher_users WHERE user_id = ?', [userId]);
        
        if (rows.length > 0) {
            res.json(rows[0]);
        } else {
            res.json({ badge: null, custom_status: null });
        }
    } catch (err) {
        console.error(err);
        res.status(500).json({ error: 'Database error' });
    }
});

// Эндпоинт для админки (сохранение значка/статуса)
app.post('/api/admin/set', async (req, res) => {
    try {
        const { secret, user_id, badge, custom_status } = req.body;
        
        if (!ADMIN_SECRET) {
            return res.status(503).json({ error: 'ADMIN_SECRET не настроен на сервере' });
        }
        if (secret !== ADMIN_SECRET) {
            return res.status(403).json({ error: 'Неверный пароль админа' });
        }

        const normalizedUserId = String(user_id ?? '').trim();
        if (!/^[1-9]\\d*$/.test(normalizedUserId)) {
            return res.status(400).json({ error: 'Некорректный ID пользователя' });
        }
        const allowedBadges = new Set(['crown', 'durov', 'major']);
        if (badge !== null && badge !== '' && !allowedBadges.has(badge)) {
            return res.status(400).json({ error: 'Некорректный значок' });
        }
        if (custom_status != null && String(custom_status).length > 100) {
            return res.status(400).json({ error: 'Статус слишком длинный (максимум 100 символов)' });
        }

        await pool.query(
            `INSERT INTO spher_users (user_id, badge, custom_status) 
             VALUES (?, ?, ?) 
             ON DUPLICATE KEY UPDATE badge = ?, custom_status = ?`,
            [user_id, badge, custom_status, badge, custom_status]
        );
        res.json({ success: true, message: 'Updated successfully' });
    } catch (err) {
        console.error(err);
        res.status(500).json({ error: 'Database error' });
    }
});

const PORT = process.env.PORT || 3000;
app.listen(PORT, () => {
    console.log(`Spher Backend is running on port ${PORT}`);
});
