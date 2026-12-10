'use strict';

const crypto = require('crypto');

module.exports = async function installSpherChatApi(app, pool, hashSecret) {
    await pool.query(`
        CREATE TABLE IF NOT EXISTS spher_chats (
            id BIGINT AUTO_INCREMENT PRIMARY KEY,
            chat_type ENUM('direct','group','channel') NOT NULL DEFAULT 'direct',
            title VARCHAR(160) NULL,
            direct_low BIGINT NULL,
            direct_high BIGINT NULL,
            created_by BIGINT NOT NULL,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
            UNIQUE KEY uq_spher_direct_pair (direct_low, direct_high),
            INDEX idx_spher_chat_created (created_at)
        )
    `);
    const [descriptionColumn] = await pool.query("SHOW COLUMNS FROM spher_chats LIKE 'description'");
    if (!descriptionColumn.length) {
        await pool.query('ALTER TABLE spher_chats ADD COLUMN description TEXT NULL');
    }

    await pool.query(`
        CREATE TABLE IF NOT EXISTS spher_chat_members (
            chat_id BIGINT NOT NULL,
            user_id BIGINT NOT NULL,
            role ENUM('owner','admin','member') NOT NULL DEFAULT 'member',
            joined_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
            PRIMARY KEY (chat_id, user_id),
            INDEX idx_spher_member_user (user_id)
        )
    `);
    await pool.query(`
        CREATE TABLE IF NOT EXISTS spher_chat_invites (
            id BIGINT AUTO_INCREMENT PRIMARY KEY,
            chat_id BIGINT NOT NULL,
            token_hash CHAR(64) NOT NULL UNIQUE,
            created_by BIGINT NOT NULL,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
            revoked_at DATETIME NULL,
            INDEX idx_spher_invite_chat (chat_id)
        )
    `);
    await pool.query(`
        CREATE TABLE IF NOT EXISTS spher_chat_folders (
            id BIGINT AUTO_INCREMENT PRIMARY KEY,
            user_id BIGINT NOT NULL,
            title VARCHAR(64) NOT NULL,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
            UNIQUE KEY uq_spher_user_folder (user_id, title),
            INDEX idx_spher_folder_user (user_id)
        )
    `);
    await pool.query(`
        CREATE TABLE IF NOT EXISTS spher_chat_folder_items (
            folder_id BIGINT NOT NULL,
            user_id BIGINT NOT NULL,
            chat_id BIGINT NOT NULL,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
            PRIMARY KEY (folder_id, chat_id),
            INDEX idx_spher_folder_items_user (user_id, folder_id)
        )
    `);
    await pool.query(`
        CREATE TABLE IF NOT EXISTS spher_messages (
            id BIGINT AUTO_INCREMENT PRIMARY KEY,
            chat_id BIGINT NOT NULL,
            sender_id BIGINT NOT NULL,
            body TEXT NOT NULL,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
            INDEX idx_spher_messages_chat (chat_id, id),
            INDEX idx_spher_messages_sender (sender_id)
        )
    `);

    async function authenticatedUser(req, res) {
        const header = String(req.get('authorization') || '');
        const token = header.startsWith('Bearer ') ? header.slice(7).trim() : '';
        if (!token) {
            res.status(401).json({ error: 'Требуется вход в Spher' });
            return null;
        }
        const [rows] = await pool.query(
            `SELECT a.user_id, a.spher_number, a.admin_number
             FROM spher_sessions s
             JOIN spher_accounts a ON a.user_id = s.user_id
             WHERE s.token_hash = ? AND s.expires_at > NOW()
             LIMIT 1`,
            [hashSecret(token)]
        );
        if (!rows.length) {
            res.status(401).json({ error: 'Сессия Spher истекла. Войди снова.' });
            return null;
        }
        return rows[0];
    }

    async function requireMembership(chatId, userId) {
        const [rows] = await pool.query(
            'SELECT role FROM spher_chat_members WHERE chat_id = ? AND user_id = ? LIMIT 1',
            [chatId, userId]
        );
        return rows[0] || null;
    }

    app.get('/api/chats', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const [items] = await pool.query(
                `SELECT c.id, c.chat_type, c.title, c.created_at,
                        (SELECT m.body FROM spher_messages m WHERE m.chat_id = c.id ORDER BY m.id DESC LIMIT 1) AS last_message,
                        (SELECT m.created_at FROM spher_messages m WHERE m.chat_id = c.id ORDER BY m.id DESC LIMIT 1) AS last_message_at,
                        (SELECT COALESCE(a.admin_number, a.spher_number) FROM spher_chat_members other
                         JOIN spher_accounts a ON a.user_id = other.user_id
                         WHERE other.chat_id = c.id AND other.user_id <> ? LIMIT 1) AS peer_spher_number
                 FROM spher_chats c
                 JOIN spher_chat_members mine ON mine.chat_id = c.id AND mine.user_id = ?
                 ORDER BY COALESCE(last_message_at, c.created_at) DESC
                 LIMIT 200`,
                [user.user_id, user.user_id]
            );
            res.json({ success: true, items });
        } catch (error) {
            console.error('Spher chats list error:', error);
            res.status(500).json({ error: 'Не удалось загрузить чаты' });
        }
    });

    app.post('/api/chats/direct', async (req, res) => {
        const peerNumber = String(req.body?.peer_spher_number || '').replace(/^\+/, '').trim();
        if (!/^\d{9,15}$/.test(peerNumber)) return res.status(400).json({ error: 'Укажи корректный номер Spher' });
        const conn = await pool.getConnection();
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const [peers] = await conn.query(
                'SELECT user_id, COALESCE(admin_number, spher_number) AS display_number FROM spher_accounts WHERE spher_number = ? OR admin_number = ? LIMIT 1',
                [peerNumber, peerNumber]
            );
            if (!peers.length) return res.status(404).json({ error: 'Пользователь Spher не найден' });
            const peerId = Number(peers[0].user_id);
            if (peerId === Number(user.user_id)) return res.status(400).json({ error: 'Нельзя создать чат с самим собой' });
            const low = Math.min(Number(user.user_id), peerId);
            const high = Math.max(Number(user.user_id), peerId);
            await conn.beginTransaction();
            let [chats] = await conn.query(
                'SELECT id FROM spher_chats WHERE chat_type = ? AND direct_low = ? AND direct_high = ? LIMIT 1 FOR UPDATE',
                ['direct', low, high]
            );
            let chatId;
            if (chats.length) {
                chatId = chats[0].id;
            } else {
                const [created] = await conn.query(
                    'INSERT INTO spher_chats (chat_type, direct_low, direct_high, created_by) VALUES (?,?,?,?)',
                    ['direct', low, high, user.user_id]
                );
                chatId = created.insertId;
                await conn.query(
                    'INSERT INTO spher_chat_members (chat_id, user_id, role) VALUES (?,?,?),(?,?,?)',
                    [chatId, low, 'member', chatId, high, 'member']
                );
            }
            await conn.commit();
            res.status(200).json({ success: true, chat_id: String(chatId), peer_spher_number: '+' + String(peers[0].display_number) });
        } catch (error) {
            await conn.rollback();
            console.error('Spher direct chat create error:', error);
            res.status(500).json({ error: 'Не удалось создать диалог' });
        } finally {
            conn.release();
        }
    });

    app.get('/api/chats/:chatId/messages', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const chatId = String(req.params.chatId);
            if (!/^\d+$/.test(chatId)) return res.status(400).json({ error: 'Некорректный ID чата' });
            if (!await requireMembership(chatId, user.user_id)) return res.status(403).json({ error: 'Нет доступа к этому чату' });
            const limit = Math.min(100, Math.max(1, Number(req.query.limit) || 50));
            const before = String(req.query.before || '');
            const params = [chatId];
            let where = 'chat_id = ?';
            if (before && /^\d+$/.test(before)) {
                where += ' AND id < ?';
                params.push(before);
            }
            params.push(limit);
            const [items] = await pool.query(
                `SELECT id, chat_id, sender_id, body, created_at
                 FROM spher_messages WHERE ${where}
                 ORDER BY id DESC LIMIT ?`,
                params
            );
            res.json({ success: true, items: items.reverse().map(m => ({ ...m, is_mine: String(m.sender_id) === String(user.user_id) })) });
        } catch (error) {
            console.error('Spher messages load error:', error);
            res.status(500).json({ error: 'Не удалось загрузить сообщения' });
        }
    });

    app.post('/api/chats/:chatId/messages', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const chatId = String(req.params.chatId);
            const body = typeof req.body?.text === 'string' ? req.body.text.trim() : '';
            if (!/^\d+$/.test(chatId)) return res.status(400).json({ error: 'Некорректный ID чата' });
            if (!body || body.length > 10000) return res.status(400).json({ error: 'Сообщение должно содержать от 1 до 10000 символов' });
            if (!await requireMembership(chatId, user.user_id)) return res.status(403).json({ error: 'Нет доступа к этому чату' });
            const [result] = await pool.query(
                'INSERT INTO spher_messages (chat_id, sender_id, body) VALUES (?,?,?)',
                [chatId, user.user_id, body]
            );
            const [items] = await pool.query(
                'SELECT id, chat_id, sender_id, body, created_at FROM spher_messages WHERE id = ?',
                [result.insertId]
            );
            res.status(201).json({ success: true, message: items[0] });
        } catch (error) {
            console.error('Spher message send error:', error);
            res.status(500).json({ error: 'Не удалось отправить сообщение' });
        }
    });

    async function createMultiUserChat(req, res, chatType) {
        const conn = await pool.getConnection();
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const title = String(req.body?.title || '').trim();
            const rawMembers = Array.isArray(req.body?.member_spher_numbers) ? req.body.member_spher_numbers : [];
            if (!title || title.length > 160) return res.status(400).json({ error: 'Название должно содержать от 1 до 160 символов' });
            if (rawMembers.length > 99) return res.status(400).json({ error: 'В одном чате может быть не более 100 участников' });
            const numbers = [...new Set(rawMembers.map(x => String(x || '').replace(/^\+/, '').trim()).filter(x => /^\d{9,15}$/.test(x)))];
            if (numbers.length !== rawMembers.length) return res.status(400).json({ error: 'Проверь номера участников Spher' });
            const memberIds = [Number(user.user_id)];
            if (numbers.length) {
                const placeholders = numbers.map(() => '?').join(',');
                const [accounts] = await conn.query(
                    `SELECT user_id FROM spher_accounts WHERE spher_number IN (${placeholders}) OR admin_number IN (${placeholders})`,
                    [...numbers, ...numbers]
                );
                if (accounts.length !== numbers.length) return res.status(404).json({ error: 'Один или несколько участников Spher не найдены' });
                for (const account of accounts) memberIds.push(Number(account.user_id));
            }
            const uniqueIds = [...new Set(memberIds)];
            await conn.beginTransaction();
            const [created] = await conn.query(
                'INSERT INTO spher_chats (chat_type, title, created_by) VALUES (?,?,?)',
                [chatType, title, user.user_id]
            );
            const values = [];
            const rows = uniqueIds.map((id, index) => {
                values.push(created.insertId, id, index === 0 ? 'owner' : 'member');
                return '(?,?,?)';
            }).join(',');
            await conn.query(
                `INSERT INTO spher_chat_members (chat_id, user_id, role) VALUES ${rows}`,
                values
            );
            await conn.commit();
            res.status(201).json({ success: true, chat_id: String(created.insertId), chat_type: chatType, title, member_count: uniqueIds.length });
        } catch (error) {
            await conn.rollback();
            console.error('Spher multi-user chat create error:', error);
            res.status(500).json({ error: 'Не удалось создать чат' });
        } finally {
            conn.release();
        }
    }

    app.post('/api/chats/group', (req, res) => createMultiUserChat(req, res, 'group'));
    app.post('/api/chats/channel', (req, res) => createMultiUserChat(req, res, 'channel'));

    app.get('/api/chats/:chatId/settings', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const chatId = String(req.params.chatId || '');
            if (!/^\d+$/.test(chatId)) return res.status(400).json({ error: 'Некорректный ID чата' });
            const [items] = await pool.query(
                `SELECT c.id, c.chat_type, c.title, c.description, c.created_by,
                        m.role, (SELECT COUNT(*) FROM spher_chat_members all_members WHERE all_members.chat_id = c.id) AS member_count
                 FROM spher_chats c
                 JOIN spher_chat_members m ON m.chat_id = c.id AND m.user_id = ?
                 WHERE c.id = ? LIMIT 1`,
                [user.user_id, chatId]
            );
            if (!items.length) return res.status(404).json({ error: 'Чат не найден или нет доступа' });
            res.json({ success: true, ...items[0], can_manage: ['owner', 'admin'].includes(items[0].role) });
        } catch (error) {
            console.error('Spher chat settings load error:', error);
            res.status(500).json({ error: 'Не удалось загрузить настройки чата' });
        }
    });

    app.put('/api/chats/:chatId/settings', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const chatId = String(req.params.chatId || '');
            if (!/^\d+$/.test(chatId)) return res.status(400).json({ error: 'Некорректный ID чата' });
            const membership = await requireMembership(chatId, user.user_id);
            if (!membership) return res.status(404).json({ error: 'Чат не найден или нет доступа' });
            if (!['owner', 'admin'].includes(membership.role)) return res.status(403).json({ error: 'Изменять настройки могут только владелец и администраторы' });
            const [chats] = await pool.query('SELECT chat_type, title, description FROM spher_chats WHERE id = ? LIMIT 1', [chatId]);
            if (!chats.length) return res.status(404).json({ error: 'Чат не найден' });
            if (chats[0].chat_type === 'direct') return res.status(400).json({ error: 'У личного чата нет настроек группы или канала' });
            const title = Object.prototype.hasOwnProperty.call(req.body || {}, 'title')
                ? String(req.body.title || '').trim().slice(0, 160)
                : chats[0].title;
            const description = Object.prototype.hasOwnProperty.call(req.body || {}, 'description')
                ? String(req.body.description || '').trim().slice(0, 1000)
                : (chats[0].description || '');
            if (!title) return res.status(400).json({ error: 'Название не может быть пустым' });
            await pool.query('UPDATE spher_chats SET title = ?, description = ? WHERE id = ?', [title, description || null, chatId]);
            res.json({ success: true, chat_id: chatId, chat_type: chats[0].chat_type, title, description });
        } catch (error) {
            console.error('Spher chat settings update error:', error);
            res.status(500).json({ error: 'Не удалось сохранить настройки чата' });
        }
    });

    app.post('/api/chats/:chatId/invite', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const chatId = String(req.params.chatId || '');
            if (!/^\d+$/.test(chatId)) return res.status(400).json({ error: 'Некорректный ID чата' });
            const membership = await requireMembership(chatId, user.user_id);
            if (!membership) return res.status(404).json({ error: 'Чат не найден или нет доступа' });
            if (!['owner', 'admin'].includes(membership.role)) {
                return res.status(403).json({ error: 'Создавать ссылки могут только владелец и администраторы' });
            }
            const [chats] = await pool.query('SELECT chat_type FROM spher_chats WHERE id = ? LIMIT 1', [chatId]);
            if (!chats.length || chats[0].chat_type === 'direct') {
                return res.status(400).json({ error: 'Ссылки доступны только для групп и каналов' });
            }
            const token = crypto.randomBytes(24).toString('hex');
            await pool.query(
                'INSERT INTO spher_chat_invites (chat_id, token_hash, created_by) VALUES (?,?,?)',
                [chatId, hashSecret(token), user.user_id]
            );
            const baseUrl = String(process.env.SPHER_PUBLIC_URL || 'https://spher-app.onrender.com').replace(/\/+$/, '');
            res.status(201).json({ success: true, invite_link: baseUrl + '/invite/' + token });
        } catch (error) {
            console.error('Spher invite create error:', error);
            res.status(500).json({ error: 'Не удалось создать ссылку приглашения' });
        }
    });

    app.get('/invite/:token', async (req, res) => {
        try {
            const token = String(req.params.token || '');
            if (!/^[a-f0-9]{48}$/.test(token)) return res.status(404).type('html').send('<h1>Приглашение не найдено</h1>');
            const [rows] = await pool.query(
                `SELECT c.title, c.chat_type
                 FROM spher_chat_invites i
                 JOIN spher_chats c ON c.id = i.chat_id
                 WHERE i.token_hash = ? AND i.revoked_at IS NULL LIMIT 1`,
                [hashSecret(token)]
            );
            if (!rows.length) return res.status(404).type('html').send('<h1>Приглашение недействительно</h1>');
            const title = String(rows[0].title || 'Чат Spher').replace(/[&<>"]/g, ch => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[ch]));
            const type = rows[0].chat_type === 'channel' ? 'канал' : 'группа';
            res.type('html').send(
                '<!doctype html><html lang="ru"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">' +
                '<title>Приглашение в Spher</title><body style="font-family:Arial,sans-serif;max-width:560px;margin:48px auto;padding:20px">' +
                '<h1>Приглашение в Spher</h1><p>Тебя приглашают вступить в ' + type + ' <b>' + title + '</b>.</p>' +
                '<p>Открой Spher, нажми «+» → «Вступить по ссылке» и вставь эту ссылку:</p>' +
                '<p><a href="' + 'https://spher-app.onrender.com/invite/' + token + '">Ссылка-приглашение</a></p>' +
                '<p>Если приложение не установлено, сначала установи Spher.</p></body></html>'
            );
        } catch (error) {
            console.error('Spher invite page error:', error);
            res.status(500).type('html').send('<h1>Не удалось открыть приглашение</h1>');
        }
    });

    app.post('/api/chats/join', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const supplied = String(req.body?.invite_link || req.body?.token || '').trim();
            const match = supplied.match(/(?:\/invite\/)?([a-f0-9]{48})\/?$/i);
            if (!match) return res.status(400).json({ error: 'Вставь корректную ссылку-приглашение Spher' });
            const [invites] = await pool.query(
                `SELECT c.id, c.title, c.chat_type
                 FROM spher_chat_invites i
                 JOIN spher_chats c ON c.id = i.chat_id
                 WHERE i.token_hash = ? AND i.revoked_at IS NULL LIMIT 1`,
                [hashSecret(match[1])]
            );
            if (!invites.length) return res.status(404).json({ error: 'Ссылка недействительна или отозвана' });
            await pool.query(
                "INSERT IGNORE INTO spher_chat_members (chat_id, user_id, role) VALUES (?,?, 'member')",
                [invites[0].id, user.user_id]
            );
            res.json({
                success: true,
                chat_id: String(invites[0].id),
                title: invites[0].title || 'Чат Spher',
                chat_type: invites[0].chat_type
            });
        } catch (error) {
            console.error('Spher invite join error:', error);
            res.status(500).json({ error: 'Не удалось вступить в чат' });
        }
    });

    app.get('/api/chat-folders', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const [folders] = await pool.query(
                'SELECT id, title FROM spher_chat_folders WHERE user_id = ? ORDER BY id',
                [user.user_id]
            );
            const [items] = await pool.query(
                'SELECT folder_id, chat_id FROM spher_chat_folder_items WHERE user_id = ?',
                [user.user_id]
            );
            const byFolder = new Map();
            for (const item of items) {
                const key = String(item.folder_id);
                if (!byFolder.has(key)) byFolder.set(key, []);
                byFolder.get(key).push(String(item.chat_id));
            }
            res.json({
                success: true,
                items: folders.map(folder => ({
                    id: String(folder.id),
                    title: folder.title,
                    chat_ids: byFolder.get(String(folder.id)) || []
                }))
            });
        } catch (error) {
            console.error('Spher folders list error:', error);
            res.status(500).json({ error: 'Не удалось загрузить папки чатов' });
        }
    });

    app.post('/api/chat-folders', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const title = String(req.body?.title || '').trim().slice(0, 64);
            if (!title) return res.status(400).json({ error: 'Название папки не может быть пустым' });
            const [result] = await pool.query(
                'INSERT INTO spher_chat_folders (user_id, title) VALUES (?,?)',
                [user.user_id, title]
            );
            res.status(201).json({ success: true, id: String(result.insertId), title });
        } catch (error) {
            if (error && error.code === 'ER_DUP_ENTRY') {
                return res.status(409).json({ error: 'Папка с таким названием уже существует' });
            }
            console.error('Spher folder create error:', error);
            res.status(500).json({ error: 'Не удалось создать папку' });
        }
    });

    app.put('/api/chat-folders/:folderId', async (req, res) => {
        const connection = await pool.getConnection();
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const folderId = String(req.params.folderId || '');
            if (!/^\d+$/.test(folderId)) return res.status(400).json({ error: 'Некорректный ID папки' });
            await connection.beginTransaction();
            const [folders] = await connection.query(
                'SELECT id, title FROM spher_chat_folders WHERE id = ? AND user_id = ? LIMIT 1 FOR UPDATE',
                [folderId, user.user_id]
            );
            if (!folders.length) {
                await connection.rollback();
                return res.status(404).json({ error: 'Папка не найдена' });
            }
            let title = folders[0].title;
            if (Object.prototype.hasOwnProperty.call(req.body || {}, 'title')) {
                title = String(req.body.title || '').trim().slice(0, 64);
                if (!title) {
                    await connection.rollback();
                    return res.status(400).json({ error: 'Название папки не может быть пустым' });
                }
                await connection.query(
                    'UPDATE spher_chat_folders SET title = ? WHERE id = ? AND user_id = ?',
                    [title, folderId, user.user_id]
                );
            }
            if (Array.isArray(req.body?.chat_ids)) {
                const chatIds = [...new Set(req.body.chat_ids.map(value => String(value || '').trim()))];
                if (chatIds.length > 200 || chatIds.some(id => !/^\d+$/.test(id))) {
                    await connection.rollback();
                    return res.status(400).json({ error: 'Проверь список чатов в папке' });
                }
                if (chatIds.length) {
                    const placeholders = chatIds.map(() => '?').join(',');
                    const [memberships] = await connection.query(
                        `SELECT chat_id FROM spher_chat_members WHERE user_id = ? AND chat_id IN (${placeholders})`,
                        [user.user_id, ...chatIds]
                    );
                    if (memberships.length !== chatIds.length) {
                        await connection.rollback();
                        return res.status(403).json({ error: 'В папку можно добавлять только свои чаты' });
                    }
                }
                await connection.query(
                    'DELETE FROM spher_chat_folder_items WHERE folder_id = ? AND user_id = ?',
                    [folderId, user.user_id]
                );
                if (chatIds.length) {
                    const values = [];
                    const tuples = chatIds.map(id => {
                        values.push(folderId, user.user_id, id);
                        return '(?,?,?)';
                    }).join(',');
                    await connection.query(
                        `INSERT INTO spher_chat_folder_items (folder_id, user_id, chat_id) VALUES ${tuples}`,
                        values
                    );
                }
            }
            await connection.commit();
            res.json({ success: true, id: folderId, title });
        } catch (error) {
            await connection.rollback();
            if (error && error.code === 'ER_DUP_ENTRY') {
                return res.status(409).json({ error: 'Папка с таким названием уже существует' });
            }
            console.error('Spher folder update error:', error);
            res.status(500).json({ error: 'Не удалось сохранить папку' });
        } finally {
            connection.release();
        }
    });

    app.delete('/api/chat-folders/:folderId', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const folderId = String(req.params.folderId || '');
            if (!/^\d+$/.test(folderId)) return res.status(400).json({ error: 'Некорректный ID папки' });
            await pool.query('DELETE FROM spher_chat_folder_items WHERE folder_id = ? AND user_id = ?', [folderId, user.user_id]);
            const [result] = await pool.query(
                'DELETE FROM spher_chat_folders WHERE id = ? AND user_id = ?',
                [folderId, user.user_id]
            );
            if (!result.affectedRows) return res.status(404).json({ error: 'Папка не найдена' });
            res.json({ success: true });
        } catch (error) {
            console.error('Spher folder delete error:', error);
            res.status(500).json({ error: 'Не удалось удалить папку' });
        }
    });

    app.get('/api/users/search', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const q = String(req.query.q || '').replace(/^\+/, '').trim();
            if (!/^\d{3,15}$/.test(q)) return res.status(400).json({ error: 'Для поиска введи минимум 3 цифры номера Spher' });
            const [items] = await pool.query(
                `SELECT user_id, spher_number, admin_number
                 FROM spher_accounts
                 WHERE (CAST(spher_number AS CHAR) LIKE ? OR CAST(admin_number AS CHAR) LIKE ?)
                   AND user_id <> ?
                 ORDER BY spher_number LIMIT 20`,
                [q + '%', q + '%', user.user_id]
            );
            res.json({ success: true, items: items.map(x => ({ spher_number: '+' + String(x.admin_number || x.spher_number) })) });
        } catch (error) {
            console.error('Spher user search error:', error);
            res.status(500).json({ error: 'Не удалось выполнить поиск' });
        }
    });

    // Spher-native contacts are stored independently of Telegram contacts.
    await pool.query(`
        CREATE TABLE IF NOT EXISTS spher_contacts (
            owner_user_id BIGINT NOT NULL,
            contact_user_id BIGINT NOT NULL,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
            PRIMARY KEY (owner_user_id, contact_user_id),
            INDEX idx_spher_contacts_contact (contact_user_id)
        )
    `);

    app.get('/api/contacts', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const [items] = await pool.query(
                `SELECT a.spher_number, a.admin_number, a.display_name, a.username
                 FROM spher_contacts c
                 JOIN spher_accounts a ON a.user_id = c.contact_user_id
                 WHERE c.owner_user_id = ?
                 ORDER BY c.created_at DESC`,
                [user.user_id]
            );
            res.json({ success: true, items: items.map(x => ({
                spher_number: '+' + String(x.admin_number || x.spher_number),
                display_name: x.display_name || 'Spher User',
                username: x.username || null
            })) });
        } catch (error) {
            console.error('Spher contacts list error:', error);
            res.status(500).json({ error: 'Не удалось загрузить контакты Spher' });
        }
    });

    app.post('/api/contacts', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const number = String(req.body?.spher_number || '').replace(/^\+/, '').trim();
            if (!/^222\d{6,12}$/.test(number)) {
                return res.status(400).json({ error: 'Укажи виртуальный номер Spher в формате +222…' });
            }
            const [peers] = await pool.query(
                'SELECT user_id FROM spher_accounts WHERE spher_number = ? OR admin_number = ? LIMIT 1',
                [number, number]
            );
            if (!peers.length) return res.status(404).json({ error: 'Пользователь Spher не найден' });
            const peerId = Number(peers[0].user_id);
            if (peerId === Number(user.user_id)) return res.status(400).json({ error: 'Нельзя добавить себя в контакты' });
            await pool.query(
                'INSERT IGNORE INTO spher_contacts (owner_user_id, contact_user_id) VALUES (?,?)',
                [user.user_id, peerId]
            );
            res.status(201).json({ success: true, spher_number: '+' + number });
        } catch (error) {
            console.error('Spher contact add error:', error);
            res.status(500).json({ error: 'Не удалось сохранить контакт Spher' });
        }
    });

    app.delete('/api/contacts/:number', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const number = String(req.params.number || '').replace(/^\+/, '').trim();
            await pool.query(
                `DELETE c FROM spher_contacts c
                 JOIN spher_accounts a ON a.user_id = c.contact_user_id
                 WHERE c.owner_user_id = ? AND (a.spher_number = ? OR a.admin_number = ?)`,
                [user.user_id, number, number]
            );
            res.json({ success: true });
        } catch (error) {
            console.error('Spher contact delete error:', error);
            res.status(500).json({ error: 'Не удалось удалить контакт Spher' });
        }
    });

    console.log('Spher native chat API ready');
};
