const express = require('express');
const mysql = require('mysql2/promise');
const cors = require('cors');
const https = require('https');
const installSpherChatApi = require('./spher-chat-api');

const app = express();
app.use(express.json({ limit: '12mb' }));
app.use(cors());

// Секретный ключ админа (можешь поменять на свой или задать в Render как ADMIN_SECRET)
const ADMIN_SECRET = process.env.ADMIN_SECRET || ''; // Admin APIs fail closed until Render secret is configured.

let pool;
async function initDb() {
    try {
        if (process.env.DATABASE_URL) {
            const dbUrl = new URL(process.env.DATABASE_URL);
            pool = mysql.createPool({
                host: dbUrl.hostname,
                port: Number(dbUrl.port || 3306),
                user: decodeURIComponent(dbUrl.username),
                password: decodeURIComponent(dbUrl.password),
                database: decodeURIComponent(dbUrl.pathname.replace(/^\//, '')),
                ssl: { rejectUnauthorized: false },
                waitForConnections: true,
                connectionLimit: 10,
                queueLimit: 0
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

        await pool.query('SELECT 1');
        console.log("Connected to Spher MySQL database!");

        await pool.query(`
            CREATE TABLE IF NOT EXISTS spher_users (
                user_id BIGINT PRIMARY KEY,
                badge VARCHAR(50) DEFAULT NULL,
                custom_status VARCHAR(100) DEFAULT NULL
            );
        `);
        console.log("Table 'spher_users' is ready!");

        await pool.query(`
            CREATE TABLE IF NOT EXISTS spher_nft_gifts (
                id BIGINT AUTO_INCREMENT PRIMARY KEY,
                name VARCHAR(120) NOT NULL,
                description TEXT,
                image_data LONGBLOB NOT NULL,
                image_mime VARCHAR(100) NOT NULL,
                animation_data LONGBLOB NULL,
                animation_mime VARCHAR(100) NULL,
                issued_by VARCHAR(120) NOT NULL,
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            );
        `);
        console.log("Table 'spher_nft_gifts' is ready!");

        await pool.query(`
            CREATE TABLE IF NOT EXISTS spher_accounts (
                user_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                telegram_user_id BIGINT NULL UNIQUE,
                telegram_username VARCHAR(64) NULL,
                phone VARCHAR(32) NULL UNIQUE,
                display_name VARCHAR(120) NULL,
                username VARCHAR(32) NULL UNIQUE,
                bio TEXT NULL,
                stars_balance BIGINT NOT NULL DEFAULT 0,
                premium_until DATETIME NULL,
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            ) AUTO_INCREMENT = 888000001;
        `);
        const [accountColumns] = await pool.query("SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'spher_accounts'");
        const existingColumns = new Set(accountColumns.map(column => column.COLUMN_NAME));
        if (!existingColumns.has('spher_number')) await pool.query('ALTER TABLE spher_accounts ADD COLUMN spher_number BIGINT NULL UNIQUE');
        if (!existingColumns.has('admin_number')) await pool.query('ALTER TABLE spher_accounts ADD COLUMN admin_number BIGINT NULL UNIQUE');
        if (!existingColumns.has('phone')) await pool.query('ALTER TABLE spher_accounts ADD COLUMN phone VARCHAR(32) NULL UNIQUE');
        if (!existingColumns.has('display_name')) await pool.query('ALTER TABLE spher_accounts ADD COLUMN display_name VARCHAR(120) NULL');
        if (!existingColumns.has('username')) await pool.query('ALTER TABLE spher_accounts ADD COLUMN username VARCHAR(32) NULL UNIQUE');
        if (!existingColumns.has('bio')) await pool.query('ALTER TABLE spher_accounts ADD COLUMN bio TEXT NULL');
        // Keep future accounts at zero until the one-time signup bonus is recorded.
        await pool.query('ALTER TABLE spher_accounts MODIFY stars_balance BIGINT NOT NULL DEFAULT 0');
        try { await pool.query('ALTER TABLE spher_accounts MODIFY telegram_user_id BIGINT NULL'); } catch (e) {}
        await pool.query(`CREATE TABLE IF NOT EXISTS spher_number_allocator (id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY) AUTO_INCREMENT = 222000000001`);
        // New public Spher IDs use +222 followed by nine digits. Keep existing IDs valid.
        await pool.query('ALTER TABLE spher_number_allocator AUTO_INCREMENT = 222000000001');
        await pool.query(`CREATE TABLE IF NOT EXISTS spher_admin_number_allocator (id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY) AUTO_INCREMENT = 888000001`);
        await pool.query(`CREATE TABLE IF NOT EXISTS spher_nft_drops (id BIGINT AUTO_INCREMENT PRIMARY KEY, gift_id BIGINT NOT NULL, title VARCHAR(160) NOT NULL, description TEXT, quantity INT NOT NULL, remaining INT NOT NULL, starts_at DATETIME NULL, ends_at DATETIME NULL, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)`);
        await pool.query(`CREATE TABLE IF NOT EXISTS spher_nft_ownership (id BIGINT AUTO_INCREMENT PRIMARY KEY, gift_id BIGINT NOT NULL, user_id BIGINT NOT NULL, drop_id BIGINT NULL, issued_by VARCHAR(120) NOT NULL, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, INDEX idx_nft_owner(user_id))`);
        await pool.query(`CREATE TABLE IF NOT EXISTS spher_admin_audit (id BIGINT AUTO_INCREMENT PRIMARY KEY, action VARCHAR(80) NOT NULL, target_user_id BIGINT NULL, details JSON NULL, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)`);
        await ensureAdminTables();
        await ensureGiftTables();
        // Backfill public +222 numbers for existing accounts without changing internal primary keys.
        const [unassigned] = await pool.query('SELECT user_id FROM spher_accounts WHERE spher_number IS NULL ORDER BY user_id');
        for (const account of unassigned) {
            const [allocated] = await pool.query('INSERT INTO spher_number_allocator () VALUES ()');
            await pool.query('UPDATE spher_accounts SET spher_number = ? WHERE user_id = ? AND spher_number IS NULL', [allocated.insertId, account.user_id]);
        }
        await pool.query(`
            CREATE TABLE IF NOT EXISTS spher_auth_codes (
                id BIGINT AUTO_INCREMENT PRIMARY KEY,
                telegram_user_id BIGINT NULL,
                phone VARCHAR(32) NULL,
                code_hash CHAR(64) NOT NULL,
                expires_at DATETIME NOT NULL,
                used_at DATETIME NULL,
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                INDEX idx_spher_auth_code (code_hash),
                INDEX idx_spher_auth_tg (telegram_user_id),
                INDEX idx_spher_auth_phone (phone)
            );
        `);
        try {
            const [codeCols] = await pool.query("SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'spher_auth_codes'");
            const codeColSet = new Set(codeCols.map(c => c.COLUMN_NAME));
            if (!codeColSet.has('phone')) await pool.query('ALTER TABLE spher_auth_codes ADD COLUMN phone VARCHAR(32) NULL');
            try { await pool.query('ALTER TABLE spher_auth_codes MODIFY telegram_user_id BIGINT NULL'); } catch (e) {}
        } catch (e) { console.error('auth_codes migration', e.message); }
        await pool.query(`
            CREATE TABLE IF NOT EXISTS spher_sessions (
                id BIGINT AUTO_INCREMENT PRIMARY KEY,
                user_id BIGINT NOT NULL,
                token_hash CHAR(64) NOT NULL UNIQUE,
                expires_at DATETIME NOT NULL,
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                INDEX idx_spher_session_user (user_id)
            );
        `);
        await pool.query(`
            CREATE TABLE IF NOT EXISTS spher_stars_ledger (
                id BIGINT AUTO_INCREMENT PRIMARY KEY,
                user_id BIGINT NOT NULL,
                amount BIGINT NOT NULL,
                balance_after BIGINT NOT NULL,
                kind VARCHAR(40) NOT NULL,
                counterparty_user_id BIGINT NULL,
                meta JSON NULL,
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                INDEX idx_stars_ledger_user (user_id, id)
            )
        `);
        // Ensure the first public Spher number starts at +888000001,
        // including databases where the accounts table already existed.
        await pool.query('ALTER TABLE spher_accounts AUTO_INCREMENT = 888000001');
        console.log("Spher account/auth tables are ready (new public numbers start at +222000000001; +888 is admin-only)!");
        await installSpherChatApi(app, pool, hashSecret);
    } catch (err) {
        console.error("Database initialization error:", err);
        if (pool) {
            try { await pool.end(); } catch (_) {}
            pool = null;
        }
        throw err;
    }
}
// Database initialization and bot polling are started after all auth helpers are defined.


// Spher account registration: a one-time code is delivered by @SpherAuthBot.
// The raw code and session token are never stored in the database.
const crypto = require('crypto');
const hashSecret = value => crypto.createHash('sha256').update(String(value)).digest('hex');
const makeCode = () => String(crypto.randomInt(0, 1000000)).padStart(6, '0');
let telegramUpdateOffset = 0;
let telegramPollingStarted = false;

async function telegramHttpsRequest(url, body, timeoutMs) {
    return new Promise((resolve, reject) => {
        const data = JSON.stringify(body);
        const request = https.request(url, {
            method: 'POST',
            headers: {
                'Content-Type': 'application/json',
                'Content-Length': Buffer.byteLength(data)
            },
            timeout: timeoutMs
        }, response => {
            let raw = '';
            response.setEncoding('utf8');
            response.on('data', chunk => { raw += chunk; });
            response.on('end', () => {
                let parsed;
                try { parsed = JSON.parse(raw); }
                catch (error) { reject(new Error('Telegram returned invalid JSON (HTTP ' + response.statusCode + ')')); return; }
                resolve({
                    ok: response.statusCode >= 200 && response.statusCode < 300,
                    status: response.statusCode,
                    json: async () => parsed
                });
            });
        });
        request.on('timeout', () => request.destroy(new Error('Telegram HTTPS request timeout')));
        request.on('error', reject);
        request.write(data);
        request.end();
    });
}

async function telegramCall(method, body) {
    const token = process.env.SPHER_BOT_TOKEN;
    if (!token) throw new Error('SPHER_BOT_TOKEN is not configured');
    let lastError;
    for (let attempt = 1; attempt <= 3; attempt++) {
        try {
            const telegramUrl = 'https://api.telegram.org/bot' + token + '/' + method;
            const timeoutMs = method === 'getUpdates' ? 35000 : 15000;
            let response;
            try {
                response = await fetch(telegramUrl, {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify(body),
                    signal: AbortSignal.timeout(timeoutMs)
                });
            } catch (fetchError) {
                // Fall back to Node's native HTTPS client if Undici fetch fails on Render.
                response = await telegramHttpsRequest(telegramUrl, body, timeoutMs);
            }
            const data = await response.json();
            if (!response.ok || !data.ok) throw new Error(data.description || ('Telegram HTTP ' + response.status));
            return data.result;
        } catch (error) {
            lastError = error;
            const retryable = error.name === 'TypeError' || error.name === 'AbortError' || error.name === 'TimeoutError' || /fetch failed|network|timeout|socket/i.test(error.message || '');
            if (!retryable || attempt === 3) break;
            await new Promise(resolve => setTimeout(resolve, attempt * 1500));
        }
    }
    const detail = lastError && lastError.cause ? lastError.message + ' (' + (lastError.cause.code || lastError.cause.message || 'network cause') + ')' : (lastError ? lastError.message : 'unknown error');
    throw new Error(detail);
}

async function sendSpherBotMenu(chatId, text) {
    await telegramCall('sendMessage', {
        chat_id: chatId,
        text,
        parse_mode: 'HTML',
        disable_web_page_preview: true,
        reply_markup: {
            keyboard: [
                [{ text: '📱 Привязать номер', request_contact: true }],
                [{ text: '🔐 Получить код' }, { text: '📲 Мой номер' }],
                [{ text: '❔ Помощь' }]
            ],
            resize_keyboard: true,
            is_persistent: true
        }
    });
}

async function ensureSpherAccountForTelegram(telegramUserId, phone) {
    const [existingPhone] = await pool.query(
        'SELECT user_id, telegram_user_id FROM spher_accounts WHERE phone = ? LIMIT 1',
        [phone]
    );
    if (existingPhone.length && String(existingPhone[0].telegram_user_id || '') !== String(telegramUserId)) {
        throw new Error('PHONE_ALREADY_LINKED');
    }
    const [existingTelegram] = await pool.query(
        'SELECT user_id, phone FROM spher_accounts WHERE telegram_user_id = ? LIMIT 1',
        [String(telegramUserId)]
    );
    if (existingTelegram.length && existingTelegram[0].phone && existingTelegram[0].phone !== phone) {
        throw new Error('TELEGRAM_ALREADY_LINKED');
    }
    await pool.query(
        'INSERT IGNORE INTO spher_accounts (telegram_user_id, phone) VALUES (?, ?)',
        [String(telegramUserId), phone]
    );
    await pool.query(
        'UPDATE spher_accounts SET phone = ? WHERE telegram_user_id = ? AND (phone IS NULL OR phone = ?)',
        [phone, String(telegramUserId), phone]
    );
    const [accounts] = await pool.query(
        'SELECT user_id, spher_number FROM spher_accounts WHERE telegram_user_id = ? LIMIT 1',
        [String(telegramUserId)]
    );
    if (!accounts.length) throw new Error('ACCOUNT_LINK_FAILED');
    if (!accounts[0].spher_number) {
        const [allocated] = await pool.query('INSERT INTO spher_number_allocator () VALUES ()');
        await pool.query('UPDATE spher_accounts SET spher_number = ? WHERE user_id = ?',
            [allocated.insertId, accounts[0].user_id]);
        accounts[0].spher_number = allocated.insertId;
    }
    return accounts[0];
}

async function issueSpherCode(chatId, telegramUserId) {
    const [recent] = await pool.query(
        'SELECT id FROM spher_auth_codes WHERE telegram_user_id = ? AND used_at IS NULL AND created_at > DATE_SUB(NOW(), INTERVAL 45 SECOND) LIMIT 1',
        [String(telegramUserId)]
    );
    if (recent.length) {
        await sendSpherBotMenu(chatId, '⏳ <b>Подожди немного</b>\n\nНовый код можно запросить через 45 секунд.');
        return;
    }
    const code = makeCode();
    await pool.query(
        'UPDATE spher_auth_codes SET used_at = NOW() WHERE telegram_user_id = ? AND used_at IS NULL',
        [String(telegramUserId)]
    );
    await pool.query(
        'INSERT INTO spher_auth_codes (telegram_user_id, code_hash, expires_at) VALUES (?, ?, DATE_ADD(NOW(), INTERVAL 10 MINUTE))',
        [String(telegramUserId), hashSecret(code)]
    );
    await sendSpherBotMenu(chatId,
        '🔐 <b>Код входа Spher</b>\n\n' +
        '<code>' + code + '</code>\n\n' +
        'Введи этот код в приложении Spher.\n' +
        '⏱ Действует 10 минут и используется один раз.\n' +
        '🛡 Никому не пересылай код — даже сотрудникам поддержки.'
    );
}

async function sendSpherNumber(chatId, telegramUserId) {
    const [accounts] = await pool.query(
        'SELECT spher_number, admin_number, stars_balance, premium_until FROM spher_accounts WHERE telegram_user_id = ? LIMIT 1',
        [String(telegramUserId)]
    );
    if (!accounts.length || !accounts[0].spher_number) {
        await sendSpherBotMenu(chatId,
            '📱 <b>Номер Spher пока не создан</b>\n\nСначала привяжи номер телефона кнопкой ниже. Затем бот покажет твой постоянный номер Spher.');
        return;
    }
    const account = accounts[0];
    await sendSpherBotMenu(chatId,
        '✨ <b>Твой профиль Spher</b>\n\n' +
        '📱 Номер: <code>' + formatSpherNumber(account.admin_number || account.spher_number) + '</code>\n' +
        '⭐ Spher Stars: <b>' + Number(account.stars_balance || 0) + '</b>\n' +
        (account.premium_until ? '💎 Premium активен' : '💠 Premium не подключён')
    );
}

async function handleSpherBotUpdate(update) {
    const message = update.message;
    if (!message || !message.chat || !message.from || message.chat.type !== 'private') return;

    if (message.contact) {
        if (String(message.contact.user_id || '') !== String(message.from.id)) {
            await sendSpherBotMenu(message.chat.id, '⚠️ Поделись именно своим контактом через кнопку «Привязать номер».');
            return;
        }
        const phone = normalizePhone(message.contact.phone_number);
        if (!phone) {
            await sendSpherBotMenu(message.chat.id, '⚠️ Не удалось распознать номер. Попробуй отправить контакт ещё раз.');
            return;
        }
        try {
            const account = await ensureSpherAccountForTelegram(message.from.id, phone);
            await sendSpherBotMenu(message.chat.id,
                '✅ <b>Номер привязан!</b>\n\n' +
                'Твой постоянный номер Spher: <code>' + formatSpherNumber(account.spher_number) + '</code>\n\n' +
                'Теперь коды входа в приложение будут приходить сюда, в этот чат.'
            );
        } catch (error) {
            const text = ['PHONE_ALREADY_LINKED', 'TELEGRAM_ALREADY_LINKED'].includes(error.message)
                ? '⚠️ Этот номер или Telegram-аккаунт уже привязан к другому профилю Spher.'
                : 'Не удалось привязать номер. Попробуй позже.';
            await sendSpherBotMenu(message.chat.id, text);
            console.error('Spher contact linking failed:', error.message);
        }
        return;
    }

    if (typeof message.text !== 'string') return;
    const command = message.text.trim().split(/\s+/)[0].toLowerCase();
    if (command === '/start' || command === '/start@spherauthbot') {
        await sendSpherBotMenu(message.chat.id,
            '🔷 <b>SPHER AUTH</b>  <b>•</b> <i>Твой номер. Твои возможности.</i>\n\n' +
            'Добро пожаловать в <b>Spher</b> — центр управления входом в твой аккаунт.\n\n' +
            '🛡 <b>Безопасно</b> — одноразовые коды для входа.\n' +
            '⚡ <b>Быстро</b> — получай код прямо в этом чате.\n' +
            '💎 <b>Всё под рукой</b> — номер Spher, Stars и Premium.\n\n' +
            '<b>Начни с привязки своего номера</b> или выбери нужное действие в меню ниже 👇'
        );
    } else if (command === '/code' || message.text === '🔐 Получить код') {
        const [accounts] = await pool.query(
            'SELECT phone FROM spher_accounts WHERE telegram_user_id = ? LIMIT 1',
            [String(message.from.id)]
        );
        if (!accounts.length || !accounts[0].phone) {
            await sendSpherBotMenu(message.chat.id, 'Сначала нажми «📱 Привязать номер» и отправь свой контакт.');
            return;
        }
        await issueSpherCode(message.chat.id, message.from.id);
    } else if (command === '/number' || message.text === '📲 Мой номер') {
        await sendSpherNumber(message.chat.id, message.from.id);
    } else if (command === '/help' || message.text === '❔ Помощь') {
        await sendSpherBotMenu(message.chat.id,
            '❔ <b>ЦЕНТР ПОМОЩИ SPHER</b>\n\n' +
            '<b>📱 Привязка номера</b>\n' +
            'Нажми «Привязать номер» и отправь свой контакт через Telegram. Привязать можно только свой контакт.\n\n' +
            '<b>🔐 Получение кода</b>\n' +
            'Нажми «Получить код». Одноразовый код придёт в этот чат. Введи его в приложении Spher. Код действует 10 минут. Повторный запрос доступен через 45 секунд.\n\n' +
            '<b>📲 Мой номер</b>\n' +
            'Показывает твой постоянный номер Spher, баланс Stars и статус Premium.\n\n' +
            '<b>⚠️ Не приходит код или не привязывается номер?</b>\n' +
            'Проверь, что ты открыл личный чат с ботом и привязываешь свой собственный номер. Если проблема остаётся, обратись в официальную поддержку Spher.\n\n' +
            '🛡 Никому не сообщай код входа — сотрудники поддержки его не запрашивают.'
        );
    }
}

async function pollSpherBot() {
    if (telegramPollingStarted) return;
    if (!process.env.SPHER_BOT_TOKEN) {
        console.error('SpherAuthBot is disabled: SPHER_BOT_TOKEN is missing.');
        return;
    }
    telegramPollingStarted = true;
    try {
        // getUpdates does not work while a webhook is configured. Clear the
        // webhook but preserve queued updates so /start can be processed here.
        await telegramCall('deleteWebhook', { drop_pending_updates: false });
        console.log('SpherAuthBot polling started; bot token is configured.');
    } catch (error) {
        console.error('SpherAuthBot startup check failed:', error.message);
    }
    while (true) {
        try {
            const updates = await telegramCall('getUpdates', {
                offset: telegramUpdateOffset,
                timeout: 25,
                allowed_updates: ['message']
            });
            for (const update of updates) {
                telegramUpdateOffset = Math.max(telegramUpdateOffset, update.update_id + 1);
                try {
                    await handleSpherBotUpdate(update);
                } catch (error) {
                    console.error('SpherAuthBot update failed:', error.message);
                }
            }
        } catch (error) {
            console.error('SpherAuthBot polling error:', error.message);
            await new Promise(resolve => setTimeout(resolve, 5000));
        }
    }
}

// Start the database first, then the bot long-polling loop.
initDb()
    .then(() => pollSpherBot())
    .catch(error => {
        console.error('Spher startup failed:', error);
        process.exit(1);
    });

// Lightweight operational check; verifies MySQL without exposing credentials.
app.get('/api/health', async (req, res) => {
    try {
        if (!pool) throw new Error('Database pool is not initialized');
        await pool.query('SELECT 1');
        res.json({
            status: 'ok',
            database: 'connected',
            botConfigured: Boolean(process.env.SPHER_BOT_TOKEN),
            botPollingStarted: telegramPollingStarted
        });
    } catch (error) {
        console.error('Spher health check failed:', error.message);
        res.status(503).json({
            status: 'error',
            database: 'unavailable',
            botConfigured: Boolean(process.env.SPHER_BOT_TOKEN)
        });
    }
});

// Phone auth API: the verified phone is linked to the user's private SpherAuthBot chat.
// Login codes are delivered in Telegram; no SMS-provider credentials are exposed to the app.
app.post('/api/auth/phone/request', async (req, res) => {
    const phone = normalizeLoginIdentifier(req.body?.phone);
    if (!phone) return res.status(400).json({ success: false, error: 'Укажи номер Spher в формате +222 000 000 001' });
    try {
        const isSpherNumber = /^\+222(?:\d{6}|\d{9})$/.test(phone);
        const numberIds = isSpherNumber ? spherNumberLookupValues(phone) : [];
        const [accounts] = await pool.query(
            isSpherNumber
                ? 'SELECT telegram_user_id FROM spher_accounts WHERE spher_number IN (?, ?) ORDER BY (spher_number = ?) DESC LIMIT 1'
                : 'SELECT telegram_user_id FROM spher_accounts WHERE phone = ? LIMIT 1',
            isSpherNumber ? [numberIds[0], numberIds[1] || numberIds[0], numberIds[0]] : [phone]
        );
        if (!accounts.length || !accounts[0].telegram_user_id) {
            return res.status(409).json({
                success: false,
                error: 'Сначала открой @SpherAuthBot и привяжи этот номер кнопкой «Привязать номер».'
            });
        }
        const telegramUserId = String(accounts[0].telegram_user_id);
        const [recent] = await pool.query(
            'SELECT id FROM spher_auth_codes WHERE phone = ? AND used_at IS NULL AND created_at > DATE_SUB(NOW(), INTERVAL 45 SECOND) LIMIT 1',
            [phone]
        );
        if (recent.length) return res.status(429).json({ success: false, error: 'Подожди 45 секунд перед повторным запросом кода.' });

        const code = makeCode();
        await pool.query('UPDATE spher_auth_codes SET used_at = NOW() WHERE phone = ? AND used_at IS NULL', [phone]);
        await pool.query(
            'INSERT INTO spher_auth_codes (telegram_user_id, phone, code_hash, expires_at) VALUES (?, ?, ?, DATE_ADD(NOW(), INTERVAL 10 MINUTE))',
            [telegramUserId, phone, hashSecret(code)]
        );
        await telegramCall('sendMessage', {
            chat_id: telegramUserId,
            text: '🔐 Код входа Spher: ' + code + '\n\nВведи его в приложении. Код действует 10 минут и используется один раз. Никому не пересылай его.'
        });
        return res.json({ success: true, status: 'sent_to_telegram', delivery: 'telegram', expires_in: 600 });
    } catch (error) {
        console.error('Spher phone code delivery failed:', error.message);
        return res.status(500).json({ success: false, error: 'Не удалось отправить код в @SpherAuthBot. Попробуй позже.' });
    }
});


async function ensureSpherSignupBonus(connection, userId, currentBalance) {
    const [accountRows] = await connection.query(
        'SELECT stars_balance FROM spher_accounts WHERE user_id = ? LIMIT 1 FOR UPDATE',
        [userId]
    );
    let balance = accountRows.length
        ? Math.max(0, Number(accountRows[0].stars_balance || 0))
        : Math.max(0, Number(currentBalance || 0));
    const [latestLedgerRows] = await connection.query(
        'SELECT balance_after FROM spher_stars_ledger WHERE user_id = ? ORDER BY id DESC LIMIT 1',
        [userId]
    );
    if (latestLedgerRows.length) {
        const recordedBalance = Math.max(0, Number(latestLedgerRows[0].balance_after || 0));
        if (recordedBalance > balance) {
            balance = recordedBalance;
            await connection.query('UPDATE spher_accounts SET stars_balance = ? WHERE user_id = ?', [balance, userId]);
        }
    }
    const [existing] = await connection.query(
        "SELECT id, amount FROM spher_stars_ledger WHERE user_id = ? AND kind = 'signup_bonus' LIMIT 1 FOR UPDATE",
        [userId]
    );
    if (existing.length) {
        // Repair legacy zero/partial bonus entries, but never replenish Stars that were already spent.
        const alreadyGranted = Math.max(0, Number(existing[0].amount || 0));
        const missing = Math.max(0, 1500 - alreadyGranted);
        if (missing > 0) {
            const repairedBalance = balance + missing;
            await connection.query('UPDATE spher_accounts SET stars_balance = ? WHERE user_id = ?', [repairedBalance, userId]);
            await connection.query(
                'UPDATE spher_stars_ledger SET amount = ?, balance_after = ?, meta = ? WHERE id = ?',
                [1500, repairedBalance, JSON.stringify({ note: 'Стартовый бонус Spher (восстановлен)' }), existing[0].id]
            );
            return repairedBalance;
        }
        return balance;
    }
    const nextBalance = Math.max(balance, 1500);
    const granted = nextBalance - balance;
    if (granted > 0) {
        await connection.query('UPDATE spher_accounts SET stars_balance = ? WHERE user_id = ?', [nextBalance, userId]);
    }
    await connection.query(
        'INSERT INTO spher_stars_ledger (user_id, amount, balance_after, kind, meta) VALUES (?,?,?,?,?)',
        [userId, granted, nextBalance, 'signup_bonus', JSON.stringify({ note: 'Стартовый бонус Spher' })]
    );
    return nextBalance;
}

app.post('/api/auth/phone/verify', async (req, res) => {
    const phone = normalizeLoginIdentifier(req.body?.phone);
    const isSpherNumber = /^\+222(?:\d{6}|\d{9})$/.test(phone || '');
    const code = String(req.body?.code || '').trim();
    const displayName = String(req.body?.display_name || '').trim().slice(0, 120) || null;
    if (!phone || !/^\d{6}$/.test(code)) {
        return res.status(400).json({ success: false, error: 'Проверь номер телефона и шестизначный код.' });
    }
    let connection;
    try {
        connection = await pool.getConnection();
        await connection.beginTransaction();
        const [codes] = await connection.query(
            'SELECT id FROM spher_auth_codes WHERE phone = ? AND code_hash = ? AND used_at IS NULL AND expires_at > NOW() ORDER BY id DESC LIMIT 1 FOR UPDATE',
            [phone, hashSecret(code)]
        );
        if (!codes.length) {
            await connection.rollback();
            return res.status(401).json({ success: false, error: 'Код неверный, уже использован или истёк.' });
        }
        await connection.query('UPDATE spher_auth_codes SET used_at = NOW() WHERE id = ?', [codes[0].id]);
        const numberIds = isSpherNumber ? spherNumberLookupValues(phone) : [];
        let [accounts] = await connection.query(
            isSpherNumber
                ? 'SELECT user_id, spher_number, admin_number, stars_balance, premium_until, display_name, username FROM spher_accounts WHERE spher_number IN (?, ?) ORDER BY (spher_number = ?) DESC LIMIT 1 FOR UPDATE'
                : 'SELECT user_id, spher_number, admin_number, stars_balance, premium_until, display_name, username FROM spher_accounts WHERE phone = ? LIMIT 1 FOR UPDATE',
            isSpherNumber ? [numberIds[0], numberIds[1] || numberIds[0], numberIds[0]] : [phone]
        );
        if (!accounts.length) {
            await connection.rollback();
            return res.status(404).json({ success: false, error: 'Номер не привязан к аккаунту SpherAuthBot.' });
        }
        const account = accounts[0];
        if (displayName && !account.display_name) {
            await connection.query('UPDATE spher_accounts SET display_name = ? WHERE user_id = ?', [displayName, account.user_id]);
            account.display_name = displayName;
        }
        account.stars_balance = await ensureSpherSignupBonus(connection, account.user_id, account.stars_balance);
        const sessionToken = crypto.randomBytes(32).toString('hex');
        await connection.query(
            'INSERT INTO spher_sessions (user_id, token_hash, expires_at) VALUES (?, ?, DATE_ADD(NOW(), INTERVAL 90 DAY))',
            [account.user_id, hashSecret(sessionToken)]
        );
        await connection.commit();
        return res.json({
            success: true,
            user_id: String(account.spher_number),
            internal_user_id: String(account.user_id),
            spher_number: '+' + String(account.admin_number || account.spher_number),
            stars_balance: Number(account.stars_balance),
            premium_until: account.premium_until,
            display_name: account.display_name || displayName,
            username: account.username || null,
            session_token: sessionToken
        });
    } catch (error) {
        if (connection) await connection.rollback();
        console.error('Spher phone auth verification failed:', error.message);
        return res.status(500).json({ success: false, error: 'Не удалось завершить вход. Попробуй позже.' });
    } finally {
        if (connection) connection.release();
    }
});

app.post('/api/auth/redeem', async (req, res) => {
    const code = String(req.body?.code || '').trim();
    if (!/^\d{6}$/.test(code)) return res.status(400).json({ error: 'Введи шестизначный код из @SpherAuthBot' });
    const connection = await pool.getConnection();
    try {
        await connection.beginTransaction();
        const [codes] = await connection.query(
            'SELECT id, telegram_user_id FROM spher_auth_codes WHERE code_hash = ? AND used_at IS NULL AND expires_at > NOW() ORDER BY id DESC LIMIT 1 FOR UPDATE',
            [hashSecret(code)]
        );
        if (!codes.length) {
            await connection.rollback();
            return res.status(401).json({ error: 'Код неверный, уже использован или истёк. Отправь /start боту и получи новый.' });
        }
        const authCode = codes[0];
        await connection.query('UPDATE spher_auth_codes SET used_at = NOW() WHERE id = ?', [authCode.id]);
        await connection.query(
            'INSERT IGNORE INTO spher_accounts (telegram_user_id) VALUES (?)',
            [String(authCode.telegram_user_id)]
        );
        const [accounts] = await connection.query(
            'SELECT user_id, spher_number, admin_number, stars_balance, premium_until FROM spher_accounts WHERE telegram_user_id = ? LIMIT 1',
            [String(authCode.telegram_user_id)]
        );
        if (!accounts.length) throw new Error('Could not create Spher account');
        accounts[0].stars_balance = await ensureSpherSignupBonus(
            connection, accounts[0].user_id, accounts[0].stars_balance
        );
        if (!accounts[0].spher_number) {
            const [allocated] = await connection.query('INSERT INTO spher_number_allocator () VALUES ()');
            await connection.query('UPDATE spher_accounts SET spher_number = ? WHERE user_id = ?', [allocated.insertId, accounts[0].user_id]);
            accounts[0].spher_number = allocated.insertId;
        }
        const sessionToken = crypto.randomBytes(32).toString('hex');
        await connection.query(
            'INSERT INTO spher_sessions (user_id, token_hash, expires_at) VALUES (?, ?, DATE_ADD(NOW(), INTERVAL 30 DAY))',
            [accounts[0].user_id, hashSecret(sessionToken)]
        );
        await connection.commit();

        const spherNumber = '+' + String(accounts[0].admin_number || accounts[0].spher_number);
        // Let the user know their permanent Spher number after successful
        // registration/login. A Telegram notification failure must not undo login.
        try {
            await telegramCall('sendMessage', {
                chat_id: String(authCode.telegram_user_id),
                text: 'Готово! Твой аккаунт Spher активирован.\\n\\nТвой постоянный номер: ' + spherNumber +
                    '\\nБаланс: ' + Number(accounts[0].stars_balance) + ' Spher Stars.'
            });
        } catch (notifyError) {
            console.error('Spher account notification failed:', notifyError.message);
        }

        res.json({
            success: true,
            user_id: String(accounts[0].spher_number),
            internal_user_id: String(accounts[0].user_id),
            spher_number: spherNumber,
            stars_balance: Number(accounts[0].stars_balance),
            premium_until: accounts[0].premium_until,
            session_token: sessionToken
        });
    } catch (error) {
        await connection.rollback();
        console.error('Spher auth redeem error:', error);
        res.status(500).json({ error: 'Ошибка регистрации. Попробуй позже.' });
    } finally {
        connection.release();
    }
});

app.get('/api/auth/me', async (req, res) => {
    try {
        const authorization = String(req.get('authorization') || '');
        const token = authorization.startsWith('Bearer ') ? authorization.slice(7) : '';
        if (!token) return res.status(401).json({ error: 'Требуется вход' });
        const [rows] = await pool.query(
            'SELECT a.user_id, a.spher_number, a.admin_number, a.stars_balance, a.premium_until, a.phone, a.display_name, a.username FROM spher_sessions s JOIN spher_accounts a ON a.user_id = s.user_id WHERE s.token_hash = ? AND s.expires_at > NOW() LIMIT 1',
            [hashSecret(token)]
        );
        if (!rows.length) return res.status(401).json({ error: 'Сессия истекла. Войди снова.' });
        res.json({
            success: true,
            user_id: String(rows[0].spher_number),
            spher_number: '+' + String(rows[0].admin_number || rows[0].spher_number),
            stars_balance: Number(rows[0].stars_balance),
            premium_until: rows[0].premium_until,
            phone: rows[0].phone || null,
            display_name: rows[0].display_name || null,
            username: rows[0].username || null,
            internal_user_id: String(rows[0].user_id)
        });
    } catch (error) {
        console.error('Spher auth session error:', error);
        res.status(500).json({ error: 'Ошибка базы данных' });
    }
});

// === Собственная авторизация Spher (без Telegram) ===
function formatSpherNumber(raw) {
    const digits = String(raw || '').replace(/\D/g, '');
    if (!digits.startsWith('222') || (digits.length !== 9 && digits.length !== 12)) return '+' + digits;
    // Legacy six-digit local IDs are displayed in the current nine-digit style.
    const local = digits.slice(3).padStart(9, '0');
    return '+222 ' + local.slice(0, 3) + ' ' + local.slice(3, 6) + ' ' + local.slice(6);
}

function spherNumberLookupValues(phone) {
    const digits = String(phone || '').replace(/\D/g, '');
    if (!digits.startsWith('222')) return [];
    const exact = Number(digits);
    if (digits.length === 12) {
        // Also resolve legacy six-digit IDs whose display form was padded to nine digits.
        return [exact, Number('222' + digits.slice(-6))];
    }
    if (digits.length === 9) {
        // Accept old short IDs and their padded display form.
        return [exact, Number('222' + digits.slice(3).padStart(9, '0'))];
    }
    return [exact];
}

function normalizeLoginIdentifier(raw) {
    if (!raw) return null;
    let value = String(raw).trim().replace(/[\s()-]/g, '');
    if (value.startsWith('00')) value = '+' + value.slice(2);
    if (!value.startsWith('+') && /^222(?:\d{6}|\d{9})$/.test(value)) value = '+' + value;
    // Accept legacy six-digit IDs and current nine-digit public Spher IDs.
    if (/^\+222(?:\d{6}|\d{9})$/.test(value)) return value;
    return normalizePhone(value);
}

function normalizePhone(raw) {
    if (!raw) return null;
    let p = String(raw).replace(/[^\d+]/g, '');
    if (p.startsWith('00')) p = '+' + p.slice(2);
    if (!p.startsWith('+') && p.length >= 10) p = '+' + p;
    if (p.length < 11 || p.length > 16) return null;
    return p;
}

app.post('/api/auth/request-code', async (req, res) => {
    try {
        const phone = normalizeLoginIdentifier(req.body?.phone);
        if (!phone) return res.status(400).json({ error: 'Укажи номер Spher в формате +222 000 000 001' });

        const [recent] = await pool.query(
            'SELECT id FROM spher_auth_codes WHERE phone = ? AND created_at > DATE_SUB(NOW(), INTERVAL 45 SECOND) AND used_at IS NULL LIMIT 1',
            [phone]
        );
        if (recent.length) {
            return res.status(429).json({ error: 'Подожди немного перед повторной отправкой кода' });
        }

        const code = makeCode();
        await pool.query('UPDATE spher_auth_codes SET used_at = NOW() WHERE phone = ? AND used_at IS NULL', [phone]);
        await pool.query(
            'INSERT INTO spher_auth_codes (phone, code_hash, expires_at) VALUES (?, ?, DATE_ADD(NOW(), INTERVAL 10 MINUTE))',
            [phone, hashSecret(code)]
        );

        console.log(`[Spher Auth] Code for ${phone}: ${code}`);
        const debugMode = process.env.SPHER_AUTH_DEBUG === '1' || process.env.NODE_ENV !== 'production';
        const payload = { success: true, message: 'Код отправлен', expires_in: 600 };
        if (debugMode) {
            payload.debug_code = code;
            payload.warning = 'debug_code только для разработки';
        }
        res.json(payload);
    } catch (error) {
        console.error('request-code error:', error);
        res.status(500).json({ error: 'Не удалось отправить код' });
    }
});

app.post('/api/auth/verify-code', async (req, res) => {
    const phone = normalizeLoginIdentifier(req.body?.phone);
    const code = String(req.body?.code || '').trim();
    const displayName = (req.body?.display_name || '').toString().trim().slice(0, 120) || null;

    if (!phone) return res.status(400).json({ error: 'Укажи номер телефона' });
    if (!/^\d{6}$/.test(code)) return res.status(400).json({ error: 'Код должен состоять из 6 цифр' });

    const connection = await pool.getConnection();
    try {
        await connection.beginTransaction();
        const [codes] = await connection.query(
            'SELECT id FROM spher_auth_codes WHERE phone = ? AND code_hash = ? AND used_at IS NULL AND expires_at > NOW() ORDER BY id DESC LIMIT 1 FOR UPDATE',
            [phone, hashSecret(code)]
        );
        if (!codes.length) {
            await connection.rollback();
            return res.status(401).json({ error: 'Код неверный, уже использован или истёк' });
        }
        await connection.query('UPDATE spher_auth_codes SET used_at = NOW() WHERE id = ?', [codes[0].id]);

        let [accounts] = await connection.query(
            'SELECT user_id, spher_number, admin_number, stars_balance, premium_until, display_name FROM spher_accounts WHERE phone = ? LIMIT 1',
            [phone]
        );

        if (!accounts.length) {
            const [insertResult] = await connection.query(
                'INSERT INTO spher_accounts (phone, display_name, stars_balance) VALUES (?, ?, 1500)',
                [phone, displayName]
            );
            const newUserId = insertResult.insertId;
            const [allocated] = await connection.query('INSERT INTO spher_number_allocator () VALUES ()');
            await connection.query('UPDATE spher_accounts SET spher_number = ? WHERE user_id = ?', [allocated.insertId, newUserId]);
            await connection.query(
                'INSERT INTO spher_stars_ledger (user_id, amount, balance_after, kind, meta) VALUES (?,?,?,?,?)',
                [newUserId, 1500, 1500, 'signup_bonus', JSON.stringify({ note: 'Стартовый баланс' })]
            );
            [accounts] = await connection.query(
                'SELECT user_id, spher_number, admin_number, stars_balance, premium_until, display_name FROM spher_accounts WHERE user_id = ? LIMIT 1',
                [newUserId]
            );
        } else if (displayName && !accounts[0].display_name) {
            await connection.query('UPDATE spher_accounts SET display_name = ? WHERE user_id = ?', [displayName, accounts[0].user_id]);
        }

        const account = accounts[0];
        if (!account.spher_number) {
            const [allocated] = await connection.query('INSERT INTO spher_number_allocator () VALUES ()');
            await connection.query('UPDATE spher_accounts SET spher_number = ? WHERE user_id = ?', [allocated.insertId, account.user_id]);
            account.spher_number = allocated.insertId;
        }

        const sessionToken = crypto.randomBytes(32).toString('hex');
        await connection.query(
            'INSERT INTO spher_sessions (user_id, token_hash, expires_at) VALUES (?, ?, DATE_ADD(NOW(), INTERVAL 90 DAY))',
            [account.user_id, hashSecret(sessionToken)]
        );
        await connection.commit();

        res.json({
            success: true,
            user_id: String(account.spher_number),
            spher_number: '+' + String(account.admin_number || account.spher_number),
            stars_balance: Number(account.stars_balance),
            premium_until: account.premium_until,
            display_name: account.display_name || displayName,
            username: account.username || null,
            session_token: sessionToken
        });
    } catch (error) {
        await connection.rollback();
        console.error('verify-code error:', error);
        res.status(500).json({ error: 'Ошибка входа. Попробуй позже.' });
    } finally {
        connection.release();
    }
});

app.post('/api/auth/logout', async (req, res) => {
    try {
        const authorization = String(req.get('authorization') || '');
        const token = authorization.startsWith('Bearer ') ? authorization.slice(7).trim() : '';
        if (!token) return res.status(400).json({ error: 'Нет токена' });
        await pool.query('DELETE FROM spher_sessions WHERE token_hash = ?', [hashSecret(token)]);
        res.json({ success: true });
    } catch (error) {
        console.error('logout error:', error);
        res.status(500).json({ error: 'Ошибка выхода' });
    }
});

// === Spher Stars economy (server-authoritative) ===
async function authAccountFromRequest(req, res) {
    const authorization = String(req.get('authorization') || '');
    const token = authorization.startsWith('Bearer ') ? authorization.slice(7).trim() : '';
    if (!token) {
        res.status(401).json({ error: 'Требуется вход' });
        return null;
    }
    const [rows] = await pool.query(
        `SELECT a.user_id, a.spher_number, a.admin_number, a.stars_balance, a.premium_until, a.display_name, a.username, a.bio
         FROM spher_sessions s JOIN spher_accounts a ON a.user_id = s.user_id
         WHERE s.token_hash = ? AND s.expires_at > NOW() LIMIT 1`,
        [hashSecret(token)]
    );
    if (!rows.length) {
        res.status(401).json({ error: 'Сессия истекла' });
        return null;
    }
    return rows[0];
}

app.get('/api/auth/sessions', async (req, res) => {
    try {
        const account = await authAccountFromRequest(req, res);
        if (!account) return;
        const authorization = String(req.get('authorization') || '');
        const token = authorization.startsWith('Bearer ') ? authorization.slice(7).trim() : '';
        const currentHash = hashSecret(token);
        const [rows] = await pool.query(
            'SELECT id, created_at, expires_at, token_hash FROM spher_sessions WHERE user_id = ? AND expires_at > NOW() ORDER BY created_at DESC',
            [account.user_id]
        );
        res.json({
            success: true,
            items: rows.map(row => ({
                id: String(row.id),
                created_at: row.created_at,
                expires_at: row.expires_at,
                is_current: row.token_hash === currentHash
            }))
        });
    } catch (error) {
        console.error('Spher sessions list error:', error.message);
        res.status(500).json({ error: 'Не удалось загрузить активные сеансы' });
    }
});

app.delete('/api/auth/sessions/:sessionId', async (req, res) => {
    try {
        const account = await authAccountFromRequest(req, res);
        if (!account) return;
        const sessionId = String(req.params.sessionId || '');
        if (!/^\d+$/.test(sessionId)) return res.status(400).json({ error: 'Некорректный ID сеанса' });
        const authorization = String(req.get('authorization') || '');
        const token = authorization.startsWith('Bearer ') ? authorization.slice(7).trim() : '';
        const [rows] = await pool.query(
            'SELECT token_hash FROM spher_sessions WHERE id = ? AND user_id = ? LIMIT 1',
            [sessionId, account.user_id]
        );
        if (!rows.length) return res.status(404).json({ error: 'Сеанс не найден' });
        if (rows[0].token_hash === hashSecret(token)) {
            return res.status(400).json({ error: 'Текущий сеанс нельзя завершить отсюда' });
        }
        await pool.query('DELETE FROM spher_sessions WHERE id = ? AND user_id = ?', [sessionId, account.user_id]);
        res.json({ success: true });
    } catch (error) {
        console.error('Spher session revoke error:', error.message);
        res.status(500).json({ error: 'Не удалось завершить сеанс' });
    }
});


app.get('/api/profile', async (req, res) => {
    let connection;
    try {
        const account = await authAccountFromRequest(req, res);
        if (!account) return;
        connection = await pool.getConnection();
        await connection.beginTransaction();
        account.stars_balance = await ensureSpherSignupBonus(connection, account.user_id, account.stars_balance);
        await connection.commit();
        res.json({
            success: true,
            internal_user_id: String(account.user_id),
            spher_number: '+' + String(account.admin_number || account.spher_number),
            display_name: account.display_name || null,
            username: account.username || null,
            bio: account.bio || null,
            stars_balance: Number(account.stars_balance),
            premium_until: account.premium_until
        });
    } catch (error) {
        if (connection) await connection.rollback();
        console.error('Spher profile load failed:', error.message);
        res.status(500).json({ error: 'Не удалось загрузить профиль Spher' });
    } finally {
        if (connection) connection.release();
    }
});

app.put('/api/profile', async (req, res) => {
    const displayName = String(req.body?.display_name || '').trim().replace(/\s+/g, ' ').slice(0, 120);
    const hasBio = Object.prototype.hasOwnProperty.call(req.body || {}, 'bio');
    const bio = hasBio ? String(req.body.bio || '').trim().slice(0, 500) : null;
    if (!displayName) return res.status(400).json({ error: 'Имя не может быть пустым' });
    try {
        const account = await authAccountFromRequest(req, res);
        if (!account) return;
        if (hasBio) {
            await pool.query('UPDATE spher_accounts SET display_name = ?, bio = ? WHERE user_id = ?', [displayName, bio, account.user_id]);
        } else {
            await pool.query('UPDATE spher_accounts SET display_name = ? WHERE user_id = ?', [displayName, account.user_id]);
        }
        res.json({ success: true, display_name: displayName, bio });
    } catch (error) {
        console.error('Spher profile update failed:', error.message);
        res.status(500).json({ error: 'Не удалось сохранить имя' });
    }
});

app.get('/api/profile/username/check', async (req, res) => {
    const username = String(req.query.username || '').trim().replace(/^@/, '');
    if (username && !/^[A-Za-z][A-Za-z0-9_]{3,30}[A-Za-z0-9]$/.test(username)) {
        return res.status(400).json({ available: false, error: 'Username: 5–32 символа, латинские буквы, цифры и _' });
    }
    try {
        const account = await authAccountFromRequest(req, res);
        if (!account) return;
        if (!username) return res.json({ available: true });
        const [rows] = await pool.query(
            'SELECT user_id FROM spher_accounts WHERE username = ? AND user_id <> ? LIMIT 1',
            [username, account.user_id]
        );
        res.json({ available: rows.length === 0 });
    } catch (error) {
        console.error('Spher username check failed:', error.message);
        res.status(500).json({ available: false, error: 'Не удалось проверить username' });
    }
});

app.put('/api/profile/username', async (req, res) => {
    const username = String(req.body?.username || '').trim().replace(/^@/, '');
    if (username && !/^[A-Za-z][A-Za-z0-9_]{3,30}[A-Za-z0-9]$/.test(username)) {
        return res.status(400).json({ error: 'Username: 5–32 символа, латинские буквы, цифры и _' });
    }
    try {
        const account = await authAccountFromRequest(req, res);
        if (!account) return;
        if (username) {
            const [taken] = await pool.query(
                'SELECT user_id FROM spher_accounts WHERE username = ? AND user_id <> ? LIMIT 1',
                [username, account.user_id]
            );
            if (taken.length) return res.status(409).json({ error: 'Этот username уже занят' });
        }
        await pool.query('UPDATE spher_accounts SET username = ? WHERE user_id = ?', [username || null, account.user_id]);
        res.json({ success: true, username: username || null });
    } catch (error) {
        if (error.code === 'ER_DUP_ENTRY') return res.status(409).json({ error: 'Этот username уже занят' });
        console.error('Spher username update failed:', error.message);
        res.status(500).json({ error: 'Не удалось сохранить username' });
    }
});

app.get('/api/stars/balance', async (req, res) => {
    let connection;
    try {
        const account = await authAccountFromRequest(req, res);
        if (!account) return;
        connection = await pool.getConnection();
        await connection.beginTransaction();
        account.stars_balance = await ensureSpherSignupBonus(connection, account.user_id, account.stars_balance);
        await connection.commit();
        res.json({
            success: true,
            stars_balance: Number(account.stars_balance),
            premium_until: account.premium_until,
            spher_number: '+' + String(account.admin_number || account.spher_number)
        });
    } catch (error) {
        if (connection) await connection.rollback();
        console.error('stars balance error:', error);
        res.status(500).json({ error: 'Не удалось получить баланс' });
    } finally {
        if (connection) connection.release();
    }
});

app.get('/api/stars/history', async (req, res) => {
    try {
        const account = await authAccountFromRequest(req, res);
        if (!account) return;
        const limit = Math.min(100, Math.max(1, parseInt(req.query.limit || '30', 10) || 30));
        const [items] = await pool.query(
            `SELECT id, amount, balance_after, kind, counterparty_user_id, meta, created_at
             FROM spher_stars_ledger WHERE user_id = ? ORDER BY id DESC LIMIT ?`,
            [account.user_id, limit]
        );
        res.json({
            success: true,
            items: items.map(x => ({
                id: String(x.id),
                amount: Number(x.amount),
                balance_after: Number(x.balance_after),
                kind: x.kind,
                counterparty_user_id: x.counterparty_user_id ? String(x.counterparty_user_id) : null,
                meta: x.meta,
                created_at: x.created_at
            }))
        });
    } catch (error) {
        console.error('stars history error:', error);
        res.status(500).json({ error: 'Не удалось получить историю' });
    }
});

app.post('/api/stars/transfer', async (req, res) => {
    const peerNumber = String(req.body?.peer_spher_number || '').replace(/^\+/, '').trim();
    const amount = Number(req.body?.amount);
    if (!/^\d{6,15}$/.test(peerNumber)) return res.status(400).json({ error: 'Укажи корректный номер Spher получателя' });
    if (!Number.isSafeInteger(amount) || amount < 1 || amount > 100000000) return res.status(400).json({ error: 'Сумма должна быть целым числом от 1' });

    const connection = await pool.getConnection();
    try {
        const account = await authAccountFromRequest(req, res);
        if (!account) return;

        await connection.beginTransaction();
        const [peers] = await connection.query(
            'SELECT user_id, COALESCE(admin_number, spher_number) AS display_number, stars_balance FROM spher_accounts WHERE spher_number = ? OR admin_number = ? LIMIT 1 FOR UPDATE',
            [peerNumber, peerNumber]
        );
        if (!peers.length) {
            await connection.rollback();
            return res.status(404).json({ error: 'Получатель не найден' });
        }
        if (Number(peers[0].user_id) === Number(account.user_id)) {
            await connection.rollback();
            return res.status(400).json({ error: 'Нельзя перевести себе' });
        }

        const [senderRows] = await connection.query(
            'SELECT user_id, stars_balance FROM spher_accounts WHERE user_id = ? LIMIT 1 FOR UPDATE',
            [account.user_id]
        );
        const senderBalance = Number(senderRows[0].stars_balance);
        if (senderBalance < amount) {
            await connection.rollback();
            return res.status(400).json({ error: 'Недостаточно Spher Stars' });
        }

        const newSender = senderBalance - amount;
        const newPeer = Number(peers[0].stars_balance) + amount;
        await connection.query('UPDATE spher_accounts SET stars_balance = ? WHERE user_id = ?', [newSender, account.user_id]);
        await connection.query('UPDATE spher_accounts SET stars_balance = ? WHERE user_id = ?', [newPeer, peers[0].user_id]);
        await connection.query(
            'INSERT INTO spher_stars_ledger (user_id, amount, balance_after, kind, counterparty_user_id, meta) VALUES (?,?,?,?,?,?)',
            [account.user_id, -amount, newSender, 'transfer_out', peers[0].user_id, JSON.stringify({ peer: '+' + peers[0].display_number })]
        );
        await connection.query(
            'INSERT INTO spher_stars_ledger (user_id, amount, balance_after, kind, counterparty_user_id, meta) VALUES (?,?,?,?,?,?)',
            [peers[0].user_id, amount, newPeer, 'transfer_in', account.user_id, JSON.stringify({ from: '+' + String(account.admin_number || account.spher_number) })]
        );
        await connection.commit();
        res.json({ success: true, stars_balance: newSender, transferred: amount, peer_spher_number: '+' + String(peers[0].display_number) });
    } catch (error) {
        await connection.rollback();
        console.error('stars transfer error:', error);
        res.status(500).json({ error: 'Не удалось выполнить перевод' });
    } finally {
        connection.release();
    }
});

// Главная страница Spher — публичный сайт проекта.
app.get('/', (req, res) => {
    res.type('html').send(`<!doctype html>
<html lang="ru">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="theme-color" content="#090914">
<meta name="description" content="Spher — самостоятельный мессенджер. Твой номер. Твои возможности.">
<title>Spher — Твой номер. Твои возможности.</title>
<style>
:root{color-scheme:dark;--bg:#090914;--panel:#111326;--muted:#a8abc4;--text:#f7f7ff;--purple:#8b5cf6;--blue:#4f8cff;--line:rgba(255,255,255,.1)}
*{box-sizing:border-box}html{scroll-behavior:smooth}body{margin:0;background:radial-gradient(ellipse at 75% 0%,rgba(91,67,190,.22),transparent 38%),radial-gradient(ellipse at 8% 35%,rgba(45,101,210,.13),transparent 34%),var(--bg);color:var(--text);font:16px/1.6 Inter,ui-sans-serif,system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif}a{color:inherit;text-decoration:none}.wrap{width:min(1120px,calc(100% - 40px));margin:auto}
header{height:78px;display:flex;align-items:center;justify-content:space-between;border-bottom:1px solid var(--line)}.brand{display:flex;align-items:center;gap:12px;font-size:21px;font-weight:850;letter-spacing:.16em}.logo{width:38px;height:38px;border-radius:13px;background:linear-gradient(135deg,#9b72ff,#4c7fff);display:grid;place-items:center;box-shadow:0 8px 30px #7258dc55;font-size:19px}.nav{display:flex;gap:28px;color:#c5c6d8;font-size:14px}.nav a:hover{color:white}.admin{padding:10px 17px;border:1px solid #ffffff26;border-radius:12px;font-size:14px;background:#ffffff08}
.hero{min-height:610px;display:grid;grid-template-columns:1.05fr .95fr;gap:48px;align-items:center;padding:72px 0 86px}.eyebrow{display:inline-flex;align-items:center;gap:9px;border:1px solid #8b5cf655;background:#8b5cf614;color:#c9b8ff;padding:7px 12px;border-radius:99px;font-size:12px;letter-spacing:.08em;text-transform:uppercase}.dot{width:7px;height:7px;border-radius:50%;background:#9c7aff;box-shadow:0 0 12px #9c7aff}h1{font-size:clamp(48px,6vw,76px);line-height:1.02;letter-spacing:-.055em;margin:24px 0 22px}h1 span{background:linear-gradient(95deg,#b89aff,#72a8ff);background-clip:text;-webkit-background-clip:text;color:transparent}.lead{font-size:18px;color:var(--muted);max-width:510px}.actions{display:flex;gap:13px;flex-wrap:wrap;margin-top:32px}.btn{display:inline-flex;align-items:center;justify-content:center;gap:9px;padding:13px 19px;border-radius:13px;font-weight:700;font-size:14px;transition:.2s}.primary{background:linear-gradient(110deg,#895cf6,#527fff);box-shadow:0 12px 35px #7559ed40}.primary:hover{transform:translateY(-2px);filter:brightness(1.1)}.secondary{border:1px solid var(--line);background:#ffffff08}.note{font-size:12px;color:#8589a8;margin-top:16px}
.preview{position:relative;min-height:420px;display:grid;place-items:center}.glow{position:absolute;width:330px;height:330px;border-radius:50%;background:linear-gradient(135deg,#885cf6,#3f85ff);filter:blur(90px);opacity:.28}.phone{position:relative;width:min(290px,80%);padding:13px;border-radius:34px;border:1px solid #ffffff2b;background:linear-gradient(150deg,#252844,#101222 65%);box-shadow:0 30px 100px #0009,0 0 0 8px #ffffff08;transform:rotate(4deg)}.screen{min-height:390px;border-radius:24px;background:linear-gradient(160deg,#171b34,#0c1020);padding:20px 16px;overflow:hidden}.screen-top{display:flex;justify-content:space-between;align-items:center;margin-bottom:25px;font-weight:800;letter-spacing:.12em}.avatar{width:38px;height:38px;border-radius:13px;background:linear-gradient(135deg,#9b72ff,#4c7fff);display:grid;place-items:center}.chat{display:flex;align-items:center;gap:11px;padding:12px 3px;border-bottom:1px solid #ffffff0d}.chat-icon{width:42px;height:42px;border-radius:15px;display:grid;place-items:center;background:#7660d533;font-size:19px}.chat b{display:block;font-size:13px}.chat small{color:#9298b8;font-size:11px}.unread{margin-left:auto;background:#795de5;border-radius:20px;padding:2px 7px;font-size:10px}.bubble{margin:20px 0 0 auto;padding:11px 13px;border-radius:15px 15px 4px 15px;background:linear-gradient(120deg,#7959dc,#4b75d9);width:78%;font-size:12px}
section{padding:75px 0}.section-head{text-align:center;max-width:650px;margin:0 auto 38px}.kicker{color:#a993ff;text-transform:uppercase;letter-spacing:.16em;font-size:11px;font-weight:800}.section-head h2{font-size:clamp(30px,4vw,43px);letter-spacing:-.04em;line-height:1.12;margin:12px 0}.section-head p{color:var(--muted);margin:0}.grid{display:grid;grid-template-columns:repeat(3,1fr);gap:15px}.feature{padding:24px;border:1px solid var(--line);border-radius:19px;background:linear-gradient(145deg,#ffffff0b,#ffffff04);min-height:178px}.feature-icon{width:43px;height:43px;border-radius:14px;display:grid;place-items:center;background:#8c6bff20;font-size:20px;margin-bottom:17px}.feature h3{margin:0 0 7px;font-size:17px}.feature p{margin:0;color:var(--muted);font-size:14px}.banner{border:1px solid #9a7aff44;border-radius:24px;padding:34px;background:radial-gradient(ellipse at 90% 20%,#7658d644,transparent 45%),linear-gradient(120deg,#17152c,#11172b);display:flex;align-items:center;justify-content:space-between;gap:25px}.banner h2{font-size:27px;line-height:1.2;margin:0 0 8px}.banner p{margin:0;color:var(--muted);font-size:14px}.status{display:inline-flex;align-items:center;gap:9px;padding:10px 13px;border-radius:12px;background:#ffffff09;border:1px solid var(--line);font-size:13px;color:#c7c9dc}.status i{width:8px;height:8px;border-radius:50%;background:#e2b45a}.status.ok i{background:#4ade80;box-shadow:0 0 10px #4ade80}
footer{margin-top:70px;border-top:1px solid var(--line);padding:28px 0;color:#8589a8;font-size:12px}.foot{display:flex;justify-content:space-between;gap:20px;align-items:center}.foot strong{color:#d9d9eb;letter-spacing:.13em}
@media(max-width:800px){.nav{display:none}.hero{grid-template-columns:1fr;padding:58px 0 45px;gap:18px}.preview{min-height:390px}.grid{grid-template-columns:repeat(2,1fr)}.banner{align-items:flex-start;flex-direction:column}}
@media(max-width:520px){.wrap{width:min(100% - 28px,1120px)}header{height:68px}.brand{font-size:18px}.hero{padding-top:48px}h1{font-size:49px}.lead{font-size:16px}.grid{grid-template-columns:1fr}.feature{min-height:0}.phone{width:260px}.screen{min-height:355px}.banner{padding:25px}.foot{align-items:flex-start;flex-direction:column}section{padding:58px 0}}
</style>
</head>
<body>
<header class="wrap">
<a class="brand" href="#"><span class="logo">S</span> SPHER</a>
<nav class="nav"><a href="#about">О проекте</a><a href="#features">Возможности</a><a href="#status">Статус</a></nav>
<a class="admin" href="/admin">Панель управления ↗</a>
</header>
<main>
<div class="wrap hero" id="about">
<div>
<div class="eyebrow"><span class="dot"></span> Новый взгляд на общение</div>
<h1>Твой номер.<br><span>Твои возможности.</span></h1>
<p class="lead">Spher — самостоятельный мессенджер для общения, сообществ и цифровых возможностей. Всё важное — в одном пространстве.</p>
<div class="actions"><a class="btn primary" href="#features">Открыть возможности <span>→</span></a><a class="btn secondary" href="/admin">Панель Spher ↗</a></div>
<div class="note">Сайт проекта Spher · Приложение готовится к дальнейшему развитию</div>
</div>
<div class="preview" aria-label="Иллюстрация интерфейса Spher"><div class="glow"></div><div class="phone"><div class="screen">
<div class="screen-top"><span>SPHER</span><span class="avatar">S</span></div>
<div class="chat"><div class="chat-icon">✦</div><div><b>Spher Updates</b><small>Новости и обновления проекта</small></div><span class="unread">2</span></div>
<div class="chat"><div class="chat-icon">◈</div><div><b>Команда</b><small>Добро пожаловать в Spher</small></div></div>
<div class="chat"><div class="chat-icon">☰</div><div><b>Сообщества</b><small>Группы и каналы</small></div></div>
<div class="bubble">Привет! Добро пожаловать в Spher ✨</div>
</div></div></div>
</div>
<section id="features"><div class="wrap">
<div class="section-head"><div class="kicker">Возможности</div><h2>Общение без лишних границ</h2><p>Основные направления, вокруг которых развивается экосистема Spher.</p></div>
<div class="grid">
<article class="feature"><div class="feature-icon">💬</div><h3>Личные чаты</h3><p>Общайся с друзьями и сохраняй важные разговоры в одном месте.</p></article>
<article class="feature"><div class="feature-icon">◉</div><h3>Группы и каналы</h3><p>Создавай сообщества, делись новостями и собирай свою аудиторию.</p></article>
<article class="feature"><div class="feature-icon">👤</div><h3>Профиль Spher</h3><p>Собственный номер, имя и персональные настройки аккаунта.</p></article>
<article class="feature"><div class="feature-icon">⭐</div><h3>Spher Stars</h3><p>Внутренняя система Stars для цифровых возможностей проекта.</p></article>
<article class="feature"><div class="feature-icon">🎁</div><h3>Подарки и NFT</h3><p>Цифровые подарки и коллекционные предметы экосистемы.</p></article>
<article class="feature"><div class="feature-icon">🔐</div><h3>Свой аккаунт</h3><p>Отдельная система аккаунтов и авторизации Spher.</p></article>
</div>
</div></section>
<section id="status"><div class="wrap"><div class="banner"><div><div class="kicker">Экосистема Spher</div><h2>Проект развивается</h2><p>Следи за обновлениями и новыми возможностями Spher.</p></div><div class="status" id="server-status"><i></i><span>Проверяем сервер…</span></div></div></div></section>
</main>
<footer><div class="wrap foot"><div><strong>SPHER</strong><div>Твой номер. Твои возможности.</div></div><div>© <span id="year"></span> Spher Project · Неофициальный независимый проект</div><a href="/admin">Администрирование ↗</a></div></footer>
<script>
document.getElementById('year').textContent=new Date().getFullYear();
fetch('/api/health').then(r=>r.json()).then(data=>{const el=document.getElementById('server-status');if(data.status==='ok'){el.classList.add('ok');el.querySelector('span').textContent='Сервер отвечает';}else{el.querySelector('span').textContent='Сервер временно недоступен';}}).catch(()=>{document.querySelector('#server-status span').textContent='Статус сервера неизвестен';});
</script>
</body>
</html>`);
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
            <p><a style="color:#7dd3fc" href="/admin/manage">Открыть управление аккаунтами, номерами, Stars и Premium →</a></p>
            <label>Пароль админа</label>
            <input type="password" id="secret" placeholder="Введи секретный ключ" >
            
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

app.get('/admin/manage', (req, res) => {
 res.type('html').send(`<!doctype html><html lang="ru"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Spher Admin — Accounts</title>
 <style>body{margin:0;background:#0b1220;color:#eef4ff;font:15px system-ui;padding:20px}main{max-width:1000px;margin:auto}section{background:#17243a;padding:18px;border-radius:14px;margin:14px 0}input,button{padding:10px;border-radius:8px;border:1px solid #38506d;background:#0d192b;color:white;margin:4px}button{background:#168bd2;border:0;cursor:pointer}table{width:100%;border-collapse:collapse}td,th{text-align:left;padding:9px;border-bottom:1px solid #38506d}#msg{white-space:pre-wrap}</style>
 <main><h1>Spher Admin · Аккаунты</h1><p><a href="/admin" style="color:#7dd3fc">← Назад</a> · <a href="/admin/nft" style="color:#7dd3fc">NFT</a></p>
 <section><label>Секрет администратора <input id="secret" type="password" autocomplete="current-password"></label><button onclick="load()">Войти / обновить список</button><div id="msg"></div></section>
 <section><h2>Пользователи</h2><div style="overflow:auto"><table><thead><tr><th>Spher ID</th><th>Telegram ID</th><th>Баланс</th><th>Premium</th><th>Управление</th></tr></thead><tbody id="users"></tbody></table></div></section>
 <section><h2>Действия с пользователем</h2><input id="uid" placeholder="Внутренний ID аккаунта"><input id="stars" type="number" placeholder="Изменение Stars (+/-)"><button onclick="act('stars')">Изменить Stars</button><input id="days" type="number" placeholder="Дней Premium (0 = отключить)"><button onclick="act('premium')">Изменить Premium</button><button onclick="act('number')">Выдать +888</button></section>
 <section><h2>Роли админов (owner / admin / support)</h2>
 <p>Bootstrap: секрет ADMIN_SECRET = owner. Либо логин/пароль индивидуального админа.</p>
 <input id="adminUser" placeholder="username админа"><input id="adminPass" type="password" placeholder="пароль админа (мин 8)">
 <select id="adminRole"><option value="support">support</option><option value="admin">admin</option><option value="owner">owner</option></select>
 <button onclick="createAdmin()">Создать/обновить админа</button>
 <button onclick="loadAdmins()">Список админов</button>
 <pre id="admins"></pre>
 </section>
 <section><h2>Журнал операций</h2><button onclick="audit()">Обновить журнал</button><pre id="log"></pre></section></main>
 <script>
 const el=id=>document.getElementById(id);
 function headers(){const h={'Content-Type':'application/json'};const s=el('secret').value;if(s)h['x-admin-secret']=s;const u=el('adminUser')&&el('adminUser').value;const p=el('adminPass')&&el('adminPass').value;if(u&&p){h['x-admin-user']=u;h['x-admin-pass']=p;}return h}
 async function load(){try{const r=await fetch('/api/admin/accounts',{headers:headers()}),d=await r.json();if(!r.ok)throw Error(d.error);el('users').innerHTML=d.items.map(x=>'<tr><td>'+x.number+'</td><td>'+(x.telegram_user_id||x.phone||'—')+'</td><td>'+x.stars_balance+'</td><td>'+(x.premium_until||'—')+'</td><td><button onclick="selectUser(\''+x.internal_user_id+'\')">Выбрать</button></td></tr>').join('');el('msg').textContent='Загружено: '+d.items.length;}catch(e){el('msg').textContent='Ошибка: '+e.message}}
 function selectUser(id){el('uid').value=id}
 async function act(kind){try{const payload={user_id:el('uid').value};let url='/api/admin/account/'+kind;if(kind==='stars')payload.amount=Number(el('stars').value);if(kind==='premium')payload.days=Number(el('days').value);const r=await fetch(url,{method:'POST',headers:headers(),body:JSON.stringify(payload)}),d=await r.json();if(!r.ok)throw Error(d.error);el('msg').textContent=kind==='number'?'Выдан номер '+d.number:'Изменение сохранено';await load()}catch(e){el('msg').textContent='Ошибка: '+e.message}}
 async function audit(){try{const r=await fetch('/api/admin/audit',{headers:headers()}),d=await r.json();if(!r.ok)throw Error(d.error);el('log').textContent=d.items.map(x=>x.created_at+' · '+x.action+' · user '+x.target_user_id+' · '+JSON.stringify(x.details)).join('\n')}catch(e){el('log').textContent=e.message}}
 async function createAdmin(){try{const r=await fetch('/api/admin/users',{method:'POST',headers:headers(),body:JSON.stringify({username:el('adminUser').value,password:el('adminPass').value,role:el('adminRole').value})});const d=await r.json();if(!r.ok)throw Error(d.error);el('msg').textContent='Админ сохранён: '+d.username+' ('+d.role+')';await loadAdmins()}catch(e){el('msg').textContent='Ошибка: '+e.message}}
 async function loadAdmins(){try{const r=await fetch('/api/admin/users',{headers:headers()});const d=await r.json();if(!r.ok)throw Error(d.error);el('admins').textContent=(d.items||[]).map(x=>'#'+x.id+' '+x.username+' · '+x.role+(x.is_active?'':' · off')).join('\\n')||'Пусто'}catch(e){el('admins').textContent=e.message}}
 </script></html>`);
});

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
        
        if (!ADMIN_SECRET || secret !== ADMIN_SECRET) {
            return res.status(403).json({ error: 'Неверный пароль админа' });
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


 
// NFT gifts admin page. Media files are stored in MySQL so they survive Render restarts.
app.get('/admin/nft', (req, res) => {
    res.type('html').send(`<!doctype html>
<html lang="ru"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Spher NFT Admin</title>
<style>
body{margin:0;background:#0b1220;color:#eef4ff;font:15px system-ui;padding:24px}
main{max-width:620px;margin:auto;background:#17243a;padding:24px;border-radius:18px}
h1{color:#62c5ff}label{display:block;margin-top:14px;color:#b7c8df}
input,textarea,button{box-sizing:border-box;width:100%;padding:12px;margin-top:6px;border-radius:9px;border:1px solid #38506d;background:#0d192b;color:white}
button{background:#168bd2;border:0;font-weight:700;margin-top:18px}
small{color:#9db1ca}#msg{margin-top:14px;white-space:pre-wrap}
.item{border-top:1px solid #38506d;padding:12px 0}
</style>
<main><h1>🎁 Spher NFT Gifts</h1>
<label>Ключ администратора<input id="secret" type="password" autocomplete="current-password"></label>
<label>Название NFT<input id="name" maxlength="120"></label>
<label>Описание<textarea id="description" rows="3"></textarea></label>
<label>Кем выпущен<input id="issuedBy" maxlength="120" placeholder="Например, Spher Team"></label>
<label>Изображение (PNG, JPG, WEBP — до 4 МБ)<input id="image" type="file" accept="image/png,image/jpeg,image/webp"></label>
<label>Анимация (GIF, WEBP, MP4 — до 4 МБ)<input id="animation" type="file" accept="image/gif,image/webp,video/mp4"></label>
<button onclick="createGift()">Создать NFT-подарок</button>
<div id="msg"></div><h2>Выпущенные NFT</h2><div id="items"></div></main>
<script>
const el=id=>document.getElementById(id);
const secret=()=>el('secret').value;
function fileData(file){return new Promise((resolve,reject)=>{if(!file){resolve(null);return}if(file.size>4*1024*1024){reject(new Error('Файл больше 4 МБ'));return}const r=new FileReader();r.onload=()=>resolve({mime:file.type,data:String(r.result).split(',')[1]});r.onerror=reject;r.readAsDataURL(file)})}
async function createGift(){try{
 const image=await fileData(el('image').files[0]);if(!image)throw new Error('Добавь изображение NFT');
 const animation=await fileData(el('animation').files[0]);
 const payload={secret:secret(),name:el('name').value,description:el('description').value,issued_by:el('issuedBy').value,image_base64:image.data,image_mime:image.mime,animation_base64:animation?.data||null,animation_mime:animation?.mime||null};
 const r=await fetch('/api/admin/nfts',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(payload)});
 const d=await r.json();if(!r.ok)throw new Error(d.error||'Не удалось создать NFT');
 el('msg').textContent='NFT создан. ID: '+d.id;el('name').value='';el('description').value='';el('image').value='';el('animation').value='';await loadGifts();
 }catch(e){el('msg').textContent='Ошибка: '+e.message}}
async function loadGifts(){if(!secret())return;const r=await fetch('/api/admin/nfts',{headers:{'x-admin-secret':secret()}});const d=await r.json();if(!r.ok){el('items').textContent=d.error||'Ошибка загрузки';return}el('items').innerHTML=d.items.map(x=>'<div class="item"><b>#'+x.id+' '+escapeHtml(x.name)+'</b><br><small>'+escapeHtml(x.issued_by)+' · '+escapeHtml(x.created_at||'')+'</small><p>'+escapeHtml(x.description||'')+'</p><button onclick="publishDrop('+x.id+', this)">Опубликовать в магазине</button><button onclick="deleteGift('+x.id+')">Удалить</button></div>').join('')||'Пока нет NFT'}
async function publishDrop(id,button){const raw=prompt('Сколько экземпляров добавить в дроп?', '100');if(raw===null)return;const quantity=Number(raw);if(!Number.isSafeInteger(quantity)||quantity<1||quantity>100000){el('msg').textContent='Укажи количество от 1 до 100000';return}try{button.disabled=true;const r=await fetch('/api/admin/nft-drops',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({secret:secret(),gift_id:id,quantity,title:'NFT Drop #'+id})});const d=await r.json();if(!r.ok)throw new Error(d.error||'Не удалось опубликовать дроп');el('msg').textContent='Дроп опубликован в магазине. ID: '+d.drop_id+' · Осталось: '+d.remaining;button.textContent='Опубликован';button.disabled=true}catch(e){el('msg').textContent='Ошибка публикации: '+e.message;button.disabled=false}}
function escapeHtml(v){return String(v).replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]))}
async function deleteGift(id){if(!confirm('Удалить NFT #'+id+'?'))return;const r=await fetch('/api/admin/nfts/'+id,{method:'DELETE',headers:{'x-admin-secret':secret()}});const d=await r.json();el('msg').textContent=r.ok?'NFT удалён':(d.error||'Ошибка');await loadGifts()}
el('secret').addEventListener('change',loadGifts);
</script></html>`);
});


// Spher account administration. All mutations require ADMIN_SECRET and are audited.
app.get('/api/admin/accounts', async (req, res) => {
    if (!(await isAdmin(req))) return res.status(403).json({ error: 'Доступ запрещён' });
    try {
        const [items] = await pool.query('SELECT user_id AS internal_user_id, telegram_user_id, telegram_username, phone, display_name, spher_number, admin_number, stars_balance, premium_until, created_at FROM spher_accounts ORDER BY created_at DESC LIMIT 500');
        res.json({ items: items.map(x => ({ ...x, user_id: String(x.internal_user_id), spher_id: '+' + String(x.spher_number), number: x.admin_number ? '+' + String(x.admin_number) : '+' + String(x.spher_number), stars_balance: Number(x.stars_balance), phone: x.phone || null })) });
    } catch (e) { console.error(e); res.status(500).json({ error: 'Не удалось загрузить пользователей' }); }
});
app.post('/api/admin/account/number', async (req, res) => {
    if (!(await isAdmin(req))) return res.status(403).json({ error: 'Доступ запрещён' });
    const userId = String(req.body?.user_id || '').trim();
    if (!/^\d+$/.test(userId)) return res.status(400).json({ error: 'Укажи внутренний ID пользователя' });
    const conn = await pool.getConnection();
    try {
        await conn.beginTransaction();
        const [users] = await conn.query('SELECT user_id, admin_number FROM spher_accounts WHERE user_id = ? FOR UPDATE', [userId]);
        if (!users.length) { await conn.rollback(); return res.status(404).json({ error: 'Пользователь не найден' }); }
        if (users[0].admin_number) { await conn.rollback(); return res.status(409).json({ error: 'У пользователя уже есть +888 номер' }); }
        const [allocated] = await conn.query('INSERT INTO spher_admin_number_allocator () VALUES ()');
        await conn.query('UPDATE spher_accounts SET admin_number = ? WHERE user_id = ?', [allocated.insertId, userId]);
        await conn.query('INSERT INTO spher_admin_audit (action,target_user_id,details) VALUES (?,?,?)', ['assign_888', userId, JSON.stringify({ number: '+' + allocated.insertId })]);
        await conn.commit();
        res.json({ success: true, number: '+' + allocated.insertId });
    } catch (e) { await conn.rollback(); if (e.code === 'ER_DUP_ENTRY') return res.status(409).json({error:'Этот номер уже занят'}); console.error(e); res.status(500).json({error:'Не удалось выдать номер'}); }
    finally { conn.release(); }
});
app.post('/api/admin/account/stars', async (req, res) => {
    if (!(await isAdmin(req))) return res.status(403).json({ error: 'Доступ запрещён' });
    const userId = String(req.body?.user_id || '').trim(); const amount = Number(req.body?.amount);
    if (!/^\d+$/.test(userId) || !Number.isSafeInteger(amount) || amount < -1000000000 || amount > 1000000000) return res.status(400).json({error:'Некорректный ID или сумма'});
    const connection = await pool.getConnection();
    try {
        await connection.beginTransaction();
        const [rows] = await connection.query('SELECT stars_balance FROM spher_accounts WHERE user_id = ? LIMIT 1 FOR UPDATE', [userId]);
        if (!rows.length) {
            await connection.rollback();
            return res.status(404).json({error:'Пользователь не найден'});
        }
        const next = Math.max(0, Number(rows[0].stars_balance) + amount);
        await connection.query('UPDATE spher_accounts SET stars_balance = ? WHERE user_id = ?', [next, userId]);
        await connection.query(
            'INSERT INTO spher_stars_ledger (user_id, amount, balance_after, kind, meta) VALUES (?,?,?,?,?)',
            [userId, amount, next, 'admin_adjust', JSON.stringify({ by: 'admin' })]
        );
        await connection.query('INSERT INTO spher_admin_audit (action,target_user_id,details) VALUES (?,?,?)',['stars_adjust',userId,JSON.stringify({amount, balance_after: next})]);
        await connection.commit();
        res.json({success:true, stars_balance: next});
    } catch(e){
        await connection.rollback();
        console.error(e);
        res.status(500).json({error:'Не удалось изменить баланс'});
    } finally {
        connection.release();
    }
});
app.post('/api/admin/account/premium', async (req, res) => {
    if (!(await isAdmin(req))) return res.status(403).json({ error: 'Доступ запрещён' });
    const userId = String(req.body?.user_id || '').trim(); const days = Number(req.body?.days);
    if (!/^\d+$/.test(userId) || !Number.isInteger(days) || days < 0 || days > 36500) return res.status(400).json({error:'Некорректный ID или срок'});
    try {
        const [r] = await pool.query("UPDATE spher_accounts SET premium_until = IF(? = 0, NULL, DATE_ADD(GREATEST(COALESCE(premium_until,NOW()),NOW()), INTERVAL ? DAY)) WHERE user_id = ?",[days,days,userId]);
        if (!r.affectedRows) return res.status(404).json({error:'Пользователь не найден'});
        await pool.query('INSERT INTO spher_admin_audit (action,target_user_id,details) VALUES (?,?,?)',['premium_set',userId,JSON.stringify({days})]);
        res.json({success:true});
    } catch(e){console.error(e);res.status(500).json({error:'Не удалось изменить Premium'});}
});
app.get('/api/admin/audit', async (req,res)=>{
    if(!(await isAdmin(req))) return res.status(403).json({error:'Доступ запрещён'});
    try { const [items]=await pool.query('SELECT id,action,target_user_id,details,created_at FROM spher_admin_audit ORDER BY id DESC LIMIT 200'); res.json({items}); }
    catch(e){console.error(e);res.status(500).json({error:'Не удалось загрузить журнал'});}
});

// NFT metadata and protected administration API.
// Roles: owner > admin > support. Bootstrap still allows ADMIN_SECRET.
async function ensureAdminTables() {
    await pool.query(`
        CREATE TABLE IF NOT EXISTS spher_admin_users (
            id BIGINT AUTO_INCREMENT PRIMARY KEY,
            username VARCHAR(64) NOT NULL UNIQUE,
            password_hash CHAR(64) NOT NULL,
            role ENUM('owner','admin','support') NOT NULL DEFAULT 'support',
            is_active TINYINT(1) NOT NULL DEFAULT 1,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
        )
    `);
}

function isAdminSecret(req) {
    const supplied = req.get('x-admin-secret') || req.body?.secret;
    return Boolean(ADMIN_SECRET && supplied && supplied === ADMIN_SECRET);
}

async function resolveAdmin(req) {
    // 1) Bootstrap secret (owner-level)
    if (isAdminSecret(req)) return { role: 'owner', username: 'bootstrap' };
    // 2) Individual admin session via Basic-like header x-admin-user / x-admin-pass (hashed compare)
    const username = String(req.get('x-admin-user') || req.body?.admin_user || '').trim();
    const password = String(req.get('x-admin-pass') || req.body?.admin_pass || '');
    if (!username || !password) return null;
    try {
        await ensureAdminTables();
        const [rows] = await pool.query(
            'SELECT id, username, role FROM spher_admin_users WHERE username = ? AND password_hash = ? AND is_active = 1 LIMIT 1',
            [username, hashSecret(password)]
        );
        if (!rows.length) return null;
        return rows[0];
    } catch (e) {
        console.error('resolveAdmin', e.message);
        return null;
    }
}

function roleAtLeast(role, minimum) {
    const rank = { support: 1, admin: 2, owner: 3 };
    return (rank[role] || 0) >= (rank[minimum] || 99);
}

async function isAdmin(req, minimumRole = 'support') {
    const admin = await resolveAdmin(req);
    if (!admin) return false;
    return roleAtLeast(admin.role, minimumRole);
}

// Create / manage admin accounts (owner only, or bootstrap secret)
app.post('/api/admin/users', async (req, res) => {
    if (!(await isAdmin(req, 'owner'))) return res.status(403).json({ error: 'Только владелец' });
    const username = String(req.body?.username || '').trim().toLowerCase();
    const password = String(req.body?.password || '');
    const role = String(req.body?.role || 'support');
    if (!/^[a-z0-9._-]{3,32}$/.test(username)) return res.status(400).json({ error: 'Некорректный username' });
    if (password.length < 8) return res.status(400).json({ error: 'Пароль минимум 8 символов' });
    if (!['owner', 'admin', 'support'].includes(role)) return res.status(400).json({ error: 'Роль: owner|admin|support' });
    try {
        await ensureAdminTables();
        await pool.query(
            'INSERT INTO spher_admin_users (username, password_hash, role) VALUES (?,?,?) ON DUPLICATE KEY UPDATE password_hash=VALUES(password_hash), role=VALUES(role), is_active=1',
            [username, hashSecret(password), role]
        );
        await pool.query('INSERT INTO spher_admin_audit (action, details) VALUES (?,?)', ['admin_user_upsert', JSON.stringify({ username, role })]);
        res.json({ success: true, username, role });
    } catch (e) {
        console.error(e);
        res.status(500).json({ error: 'Не удалось сохранить админа' });
    }
});

app.get('/api/admin/users', async (req, res) => {
    if (!(await isAdmin(req, 'owner'))) return res.status(403).json({ error: 'Только владелец' });
    try {
        await ensureAdminTables();
        const [items] = await pool.query('SELECT id, username, role, is_active, created_at FROM spher_admin_users ORDER BY id');
        res.json({ success: true, items });
    } catch (e) {
        res.status(500).json({ error: 'Ошибка загрузки' });
    }
});
app.get('/api/admin/nfts', async (req, res) => {
    if (!(await isAdmin(req))) return res.status(403).json({ error: 'Доступ запрещён' });
    try {
        const [items] = await pool.query('SELECT id, name, description, issued_by, created_at, image_mime, animation_mime FROM spher_nft_gifts ORDER BY id DESC');
        res.json({ items: items.map(x => ({ ...x, image_url: '/api/nft/' + x.id + '/image', animation_url: x.animation_mime ? '/api/nft/' + x.id + '/animation' : null })) });
    } catch (err) {
        console.error(err); res.status(500).json({ error: 'Ошибка базы данных' });
    }
});
app.post('/api/admin/nfts', async (req, res) => {
    if (!(await isAdmin(req))) return res.status(403).json({ error: 'Доступ запрещён' });
    try {
        const { name, description, issued_by, image_base64, image_mime, animation_base64, animation_mime } = req.body;
        const allowedImage = ['image/png', 'image/jpeg', 'image/webp'];
        const allowedAnimation = ['image/gif', 'image/webp', 'video/mp4'];
        if (!name?.trim() || !issued_by?.trim() || !image_base64 || !allowedImage.includes(image_mime)) {
            return res.status(400).json({ error: 'Нужны название, автор и изображение PNG/JPG/WEBP' });
        }
        if (name.length > 120 || issued_by.length > 120 || (description || '').length > 4000) {
            return res.status(400).json({ error: 'Слишком длинное название, описание или имя автора' });
        }
        const image = Buffer.from(image_base64, 'base64');
        const animation = animation_base64 ? Buffer.from(animation_base64, 'base64') : null;
        if (!image.length || image.length > 4 * 1024 * 1024 || (animation && (!allowedAnimation.includes(animation_mime) || animation.length > 4 * 1024 * 1024))) {
            return res.status(400).json({ error: 'Файл должен быть допустимого формата и не больше 4 МБ' });
        }
        const [result] = await pool.query(
            'INSERT INTO spher_nft_gifts (name, description, image_data, image_mime, animation_data, animation_mime, issued_by) VALUES (?, ?, ?, ?, ?, ?, ?)',
            [name.trim(), description || '', image, image_mime, animation, animation ? animation_mime : null, issued_by.trim()]
        );
        res.status(201).json({ success: true, id: result.insertId });
    } catch (err) {
        console.error(err); res.status(500).json({ error: 'Не удалось сохранить NFT' });
    }
});
app.delete('/api/admin/nfts/:id', async (req, res) => {
    if (!(await isAdmin(req))) return res.status(403).json({ error: 'Доступ запрещён' });
    try {
        await pool.query('DELETE FROM spher_nft_gifts WHERE id = ?', [req.params.id]);
        res.json({ success: true });
    } catch (err) {
        console.error(err); res.status(500).json({ error: 'Не удалось удалить NFT' });
    }
});
// === NFT drops: admin creation, public listing, atomic one-per-user claim ===
app.post('/api/admin/nft-drops', async (req, res) => {
    if (!(await isAdmin(req, 'admin'))) return res.status(403).json({ error: 'Доступ запрещён' });
    const giftId = Number(req.body?.gift_id);
    const quantity = Number(req.body?.quantity);
    const title = String(req.body?.title || '').trim();
    const description = String(req.body?.description || '').trim();
    const startsAt = req.body?.starts_at ? new Date(req.body.starts_at) : null;
    const endsAt = req.body?.ends_at ? new Date(req.body.ends_at) : null;
    if (!Number.isSafeInteger(giftId) || giftId < 1 || !Number.isSafeInteger(quantity) || quantity < 1 || quantity > 100000 || !title || title.length > 160 || description.length > 4000) {
        return res.status(400).json({ error: 'Проверь NFT ID, название и количество (1–100000).' });
    }
    if ((startsAt && Number.isNaN(startsAt.getTime())) || (endsAt && Number.isNaN(endsAt.getTime())) || (startsAt && endsAt && endsAt <= startsAt)) {
        return res.status(400).json({ error: 'Некорректные даты начала или окончания.' });
    }
    try {
        const [gifts] = await pool.query('SELECT id FROM spher_nft_gifts WHERE id = ? LIMIT 1', [giftId]);
        if (!gifts.length) return res.status(404).json({ error: 'NFT-подарок не найден.' });
        const [result] = await pool.query(
            'INSERT INTO spher_nft_drops (gift_id,title,description,quantity,remaining,starts_at,ends_at) VALUES (?,?,?,?,?,?,?)',
            [giftId, title, description || null, quantity, quantity, startsAt, endsAt]
        );
        await pool.query('INSERT INTO spher_admin_audit (action,details) VALUES (?,?)',
            ['nft_drop_created', JSON.stringify({ drop_id: result.insertId, gift_id: giftId, quantity })]);
        res.status(201).json({ success: true, drop_id: String(result.insertId), remaining: quantity });
    } catch (error) {
        console.error('NFT drop creation failed:', error);
        res.status(500).json({ error: 'Не удалось создать NFT-дроп.' });
    }
});

app.get('/api/nft-drops', async (req, res) => {
    try {
        const [rows] = await pool.query(
            `SELECT d.id, d.gift_id, d.title, d.description, d.quantity, d.remaining, d.starts_at, d.ends_at,
                    g.name AS gift_name, g.image_mime, g.animation_mime
             FROM spher_nft_drops d JOIN spher_nft_gifts g ON g.id = d.gift_id
             WHERE d.remaining > 0 AND (d.ends_at IS NULL OR d.ends_at > NOW())
             ORDER BY d.starts_at IS NULL, d.starts_at, d.id DESC LIMIT 100`
        );
        res.json({ items: rows.map(row => ({ ...row, id: String(row.id), gift_id: String(row.gift_id),
            image_url: '/api/nft/' + row.gift_id + '/image',
            animation_url: row.animation_mime ? '/api/nft/' + row.gift_id + '/animation' : null })) });
    } catch (error) {
        console.error('NFT drop listing failed:', error);
        res.status(500).json({ error: 'Не удалось загрузить NFT-дропы.' });
    }
});

app.post('/api/nft-drops/:id/claim', async (req, res) => {
    const dropId = String(req.params.id || '');
    if (!/^\d+$/.test(dropId)) return res.status(400).json({ error: 'Некорректный ID дропа.' });
    let account;
    try {
        account = await authAccountFromRequest(req, res);
        if (!account) return;
    } catch (error) {
        console.error('NFT claim auth failed:', error);
        return res.status(500).json({ error: 'Не удалось проверить вход.' });
    }
    const connection = await pool.getConnection();
    try {
        await connection.beginTransaction();
        const [drops] = await connection.query(
            'SELECT id,gift_id,title,remaining,starts_at,ends_at FROM spher_nft_drops WHERE id = ? LIMIT 1 FOR UPDATE',
            [dropId]
        );
        if (!drops.length) { await connection.rollback(); return res.status(404).json({ error: 'Дроп не найден.' }); }
        const drop = drops[0];
        if (drop.starts_at && new Date(drop.starts_at).getTime() > Date.now()) {
            await connection.rollback(); return res.status(409).json({ error: 'Дроп ещё не начался.' });
        }
        if (drop.ends_at && new Date(drop.ends_at).getTime() <= Date.now()) {
            await connection.rollback(); return res.status(410).json({ error: 'Дроп завершён.' });
        }
        if (Number(drop.remaining) < 1) {
            await connection.rollback(); return res.status(410).json({ error: 'Все NFT уже разобрали.' });
        }
        const [owned] = await connection.query(
            'SELECT id FROM spher_nft_ownership WHERE drop_id = ? AND user_id = ? LIMIT 1',
            [dropId, account.user_id]
        );
        if (owned.length) {
            await connection.rollback(); return res.status(409).json({ error: 'Ты уже получил NFT из этого дропа.' });
        }
        await connection.query(
            'INSERT INTO spher_nft_ownership (gift_id,user_id,drop_id,issued_by) VALUES (?,?,?,?)',
            [drop.gift_id, account.user_id, drop.id, 'Spher NFT Drop']
        );
        await connection.query('UPDATE spher_nft_drops SET remaining = remaining - 1 WHERE id = ? AND remaining > 0', [drop.id]);
        await connection.query('INSERT INTO spher_admin_audit (action,target_user_id,details) VALUES (?,?,?)',
            ['nft_drop_claimed', account.user_id, JSON.stringify({ drop_id: String(drop.id), gift_id: String(drop.gift_id) })]);
        await connection.commit();
        res.json({ success: true, drop_id: String(drop.id), gift_id: String(drop.gift_id), title: drop.title, remaining: Number(drop.remaining) - 1 });
    } catch (error) {
        await connection.rollback();
        if (error.code === 'ER_DUP_ENTRY') return res.status(409).json({ error: 'Этот NFT уже получен.' });
        console.error('NFT claim failed:', error);
        res.status(500).json({ error: 'Не удалось выдать NFT.' });
    } finally {
        connection.release();
    }
});

app.get('/api/nft/:id/:media(image|animation)', async (req, res) => {
    try {
        const column = req.params.media === 'image' ? 'image_data, image_mime' : 'animation_data, animation_mime';
        const [rows] = await pool.query('SELECT ' + column + ' FROM spher_nft_gifts WHERE id = ?', [req.params.id]);
        if (!rows.length || !rows[0][req.params.media + '_data']) return res.status(404).end();
        res.type(rows[0][req.params.media + '_mime']);
        res.set('Cache-Control', 'public, max-age=3600');
        res.send(rows[0][req.params.media + '_data']);
    } catch (err) {
        console.error(err); res.status(500).end();
    }
});

// === User gifts marketplace (server-authoritative prices) ===
async function ensureGiftTables() {
    await pool.query(`
        CREATE TABLE IF NOT EXISTS spher_gift_catalog (
            id BIGINT AUTO_INCREMENT PRIMARY KEY,
            name VARCHAR(120) NOT NULL,
            description TEXT,
            price_stars BIGINT NOT NULL DEFAULT 0,
            active TINYINT(1) NOT NULL DEFAULT 1,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
        )
    `);
    const [count] = await pool.query('SELECT COUNT(*) AS c FROM spher_gift_catalog');
    if (Number(count[0].c) === 0) {
        await pool.query(
            "INSERT INTO spher_gift_catalog (name, description, price_stars) VALUES ('Звезда','Классический подарок Spher',50),('Сердце','Тёплый подарок',100),('Премиум-бокс','Редкий подарок',500)"
        );
    }
}

app.get('/api/gifts', async (req, res) => {
    try {
        const account = await authAccountFromRequest(req, res);
        if (!account) return;
        await ensureGiftTables();
        const [items] = await pool.query(
            'SELECT id, name, description, price_stars FROM spher_gift_catalog WHERE active = 1 ORDER BY price_stars, id'
        );
        res.json({ success: true, items: items.map(x => ({ id: String(x.id), name: x.name, description: x.description, price_stars: Number(x.price_stars) })) });
    } catch (e) {
        console.error(e);
        res.status(500).json({ error: 'Не удалось загрузить подарки' });
    }
});

app.post('/api/gifts/send', async (req, res) => {
    const peerNumber = String(req.body?.peer_spher_number || '').replace(/^\+/, '').trim();
    const giftId = Number(req.body?.gift_id);
    if (!/^\d{6,15}$/.test(peerNumber)) return res.status(400).json({ error: 'Укажи номер получателя' });
    if (!Number.isSafeInteger(giftId) || giftId < 1) return res.status(400).json({ error: 'Некорректный gift_id' });

    const connection = await pool.getConnection();
    try {
        const account = await authAccountFromRequest(req, res);
        if (!account) return;
        await ensureGiftTables();
        await connection.beginTransaction();

        const [gifts] = await connection.query('SELECT id, name, price_stars FROM spher_gift_catalog WHERE id = ? AND active = 1 LIMIT 1', [giftId]);
        if (!gifts.length) {
            await connection.rollback();
            return res.status(404).json({ error: 'Подарок не найден' });
        }
        const price = Number(gifts[0].price_stars);

        const [peers] = await connection.query(
            'SELECT user_id, COALESCE(admin_number, spher_number) AS display_number FROM spher_accounts WHERE spher_number = ? OR admin_number = ? LIMIT 1',
            [peerNumber, peerNumber]
        );
        if (!peers.length) {
            await connection.rollback();
            return res.status(404).json({ error: 'Получатель не найден' });
        }
        if (Number(peers[0].user_id) === Number(account.user_id)) {
            await connection.rollback();
            return res.status(400).json({ error: 'Нельзя отправить подарок себе' });
        }

        const [senderRows] = await connection.query('SELECT stars_balance FROM spher_accounts WHERE user_id = ? LIMIT 1 FOR UPDATE', [account.user_id]);
        const balance = Number(senderRows[0].stars_balance);
        if (balance < price) {
            await connection.rollback();
            return res.status(400).json({ error: 'Недостаточно Stars для подарка' });
        }
        const next = balance - price;
        await connection.query('UPDATE spher_accounts SET stars_balance = ? WHERE user_id = ?', [next, account.user_id]);
        await connection.query(
            'INSERT INTO spher_stars_ledger (user_id, amount, balance_after, kind, counterparty_user_id, meta) VALUES (?,?,?,?,?,?)',
            [account.user_id, -price, next, 'gift_send', peers[0].user_id, JSON.stringify({ gift_id: giftId, gift: gifts[0].name, peer: '+' + peers[0].display_number })]
        );
        // Track ownership-like receipt for recipient
        await connection.query(
            'INSERT INTO spher_nft_ownership (gift_id, user_id, issued_by) VALUES (?,?,?)',
            [giftId, peers[0].user_id, 'user_gift']
        ).catch(() => {});
        await connection.commit();
        res.json({ success: true, stars_balance: next, gift: gifts[0].name, peer_spher_number: '+' + peers[0].display_number });
    } catch (e) {
        await connection.rollback();
        console.error('gift send', e);
        res.status(500).json({ error: 'Не удалось отправить подарок' });
    } finally {
        connection.release();
    }
});

const PORT = process.env.PORT || 3000;
app.listen(PORT, () => {
    console.log(`Spher Backend is running on port ${PORT}`);
});
