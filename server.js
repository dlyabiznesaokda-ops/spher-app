const express = require('express');
const mysql = require('mysql2/promise');
const cors = require('cors');

const app = express();
app.use(express.json());
app.use(cors());

// Параметры подключения к твоему MySQL на Aiven
const dbConfig = {
    host: process.env.DB_HOST || 'mysql-a4e6c33-dlyabiznesaokda-0d90.h.aivencloud.com',
    user: process.env.DB_USER || 'avnadmin',
    password: process.env.DB_PASSWORD, // Будет браться из настроек Render
    database: process.env.DB_NAME || 'defaultdb',
    port: process.env.DB_PORT || 21198,
    ssl: { rejectUnauthorized: false }
};

let pool;
async function initDb() {
    try {
        pool = mysql.createPool(dbConfig);
        console.log("Connected to Aiven MySQL database!");

        // Автоматически создаем таблицу при запуске сервера, если её еще нет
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
        const { user_id, badge, custom_status } = req.body;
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
