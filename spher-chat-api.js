'use strict';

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

    await pool.query(`
        CREATE TABLE IF NOT EXISTS spher_attachments (
            id BIGINT AUTO_INCREMENT PRIMARY KEY,
            chat_id BIGINT NOT NULL,
            uploader_id BIGINT NOT NULL,
            file_name VARCHAR(160) NOT NULL,
            mime_type VARCHAR(80) NOT NULL,
            file_size INT NOT NULL,
            file_data MEDIUMBLOB NOT NULL,
            created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
            INDEX idx_spher_attachments_chat (chat_id, id)
        )
    `);
    try { await pool.query("ALTER TABLE spher_messages ADD COLUMN attachment_id BIGINT NULL"); }
    catch (error) { if (error.code !== 'ER_DUP_FIELDNAME') throw error; }
    try { await pool.query("ALTER TABLE spher_messages ADD COLUMN message_type VARCHAR(20) NOT NULL DEFAULT 'text'"); }
    catch (error) { if (error.code !== 'ER_DUP_FIELDNAME') throw error; }

    await pool.query(`
        CREATE TABLE IF NOT EXISTS spher_chat_reads (
            chat_id BIGINT NOT NULL,
            user_id BIGINT NOT NULL,
            last_read_message_id BIGINT NOT NULL DEFAULT 0,
            updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
            PRIMARY KEY (chat_id, user_id),
            INDEX idx_spher_chat_reads_user (user_id)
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
                        (SELECT m.id FROM spher_messages m WHERE m.chat_id = c.id ORDER BY m.id DESC LIMIT 1) AS last_message_id,
                        (SELECT m.sender_id FROM spher_messages m WHERE m.chat_id = c.id ORDER BY m.id DESC LIMIT 1) AS last_message_sender_id,
                        (SELECT m.body FROM spher_messages m WHERE m.chat_id = c.id ORDER BY m.id DESC LIMIT 1) AS last_message,
                        (SELECT m.created_at FROM spher_messages m WHERE m.chat_id = c.id ORDER BY m.id DESC LIMIT 1) AS last_message_at,
                        (SELECT COUNT(*) FROM spher_messages unread
                         WHERE unread.chat_id = c.id
                           AND unread.sender_id <> ?
                           AND unread.id > COALESCE((SELECT r.last_read_message_id FROM spher_chat_reads r
                                                     WHERE r.chat_id = c.id AND r.user_id = ? LIMIT 1), 0)
                        ) AS unread_count,
                        (SELECT COALESCE(a.admin_number, a.spher_number) FROM spher_chat_members other
                         JOIN spher_accounts a ON a.user_id = other.user_id
                         WHERE other.chat_id = c.id AND other.user_id <> ? LIMIT 1) AS peer_spher_number
                 FROM spher_chats c
                 JOIN spher_chat_members mine ON mine.chat_id = c.id AND mine.user_id = ?
                 ORDER BY COALESCE(last_message_at, c.created_at) DESC
                 LIMIT 200`,
                [user.user_id, user.user_id, user.user_id, user.user_id]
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
            // The unique direct-pair key makes creation idempotent even when both
            // participants start the same dialog at nearly the same time.
            const [created] = await conn.query(
                `INSERT INTO spher_chats (chat_type, direct_low, direct_high, created_by)\n                 VALUES (?,?,?,?)\n                 ON DUPLICATE KEY UPDATE id = LAST_INSERT_ID(id)`,
                ['direct', low, high, user.user_id]
            );
            const chatId = created.insertId;
            await conn.query(
                'INSERT IGNORE INTO spher_chat_members (chat_id, user_id, role) VALUES (?,?,?),(?,?,?)',
                [chatId, low, 'member', chatId, high, 'member']
            );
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

    app.post('/api/chats/:chatId/read', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const chatId = String(req.params.chatId);
            const messageId = String(req.body?.last_read_message_id || '');
            if (!/^\d+$/.test(chatId) || !/^\d+$/.test(messageId)) {
                return res.status(400).json({ error: 'Некорректный ID чата или сообщения' });
            }
            if (!await requireMembership(chatId, user.user_id)) {
                return res.status(403).json({ error: 'Нет доступа к этому чату' });
            }
            const [messages] = await pool.query(
                'SELECT id FROM spher_messages WHERE id = ? AND chat_id = ? LIMIT 1',
                [messageId, chatId]
            );
            if (!messages.length) return res.status(404).json({ error: 'Сообщение не найдено в этом чате' });
            await pool.query(
                `INSERT INTO spher_chat_reads (chat_id, user_id, last_read_message_id)
                 VALUES (?, ?, ?)
                 ON DUPLICATE KEY UPDATE
                    last_read_message_id = GREATEST(last_read_message_id, VALUES(last_read_message_id)),
                    updated_at = CURRENT_TIMESTAMP`,
                [chatId, user.user_id, messageId]
            );
            res.json({ success: true, chat_id: chatId, last_read_message_id: messageId });
        } catch (error) {
            console.error('Spher chat read receipt error:', error);
            res.status(500).json({ error: 'Не удалось обновить статус прочтения' });
        }
    });

    const allowedAttachmentTypes = new Set(['image/jpeg', 'image/png', 'image/webp', 'application/pdf', 'audio/mp4']);

    app.post('/api/chats/:chatId/attachments', async (req, res) => {
        let conn = null;
        try {
            conn = await pool.getConnection();
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const chatId = String(req.params.chatId || '');
            if (!/^\d+$/.test(chatId)) return res.status(400).json({ error: 'Некорректный ID чата' });
            if (!await requireMembership(chatId, user.user_id)) return res.status(403).json({ error: 'Нет доступа к этому чату' });
            const mimeType = String(req.body?.mime_type || '').toLowerCase();
            const fileName = String(req.body?.file_name || 'attachment').replaceAll('/', '_').replaceAll(String.fromCharCode(92), '_').replace(/[\x00-\x1f\x7f]/g, '_').slice(0, 160);
            const encoded = String(req.body?.data_base64 || '');
            if (!allowedAttachmentTypes.has(mimeType)) return res.status(415).json({ error: 'Разрешены JPG, PNG, WEBP, PDF и голосовые сообщения M4A' });
            if (!encoded || encoded.length > 5_600_000 || !/^[A-Za-z0-9+/]+={0,2}$/.test(encoded)) {
                return res.status(413).json({ error: 'Файл слишком большой или имеет неверный формат' });
            }
            const fileData = Buffer.from(encoded, 'base64');
            if (!fileData.length || fileData.length > 4 * 1024 * 1024 || fileData.toString('base64') !== encoded) {
                return res.status(413).json({ error: 'Максимальный размер файла — 4 МБ' });
            }
            if (mimeType === 'image/jpeg' && !(fileData[0] === 0xff && fileData[1] === 0xd8)) return res.status(400).json({ error: 'Файл не соответствует типу JPEG' });
            if (mimeType === 'image/png' && fileData.subarray(0, 8).toString('hex') !== '89504e470d0a1a0a') return res.status(400).json({ error: 'Файл не соответствует типу PNG' });
            if (mimeType === 'image/webp' && (fileData.subarray(0, 4).toString() !== 'RIFF' || fileData.subarray(8, 12).toString() !== 'WEBP')) return res.status(400).json({ error: 'Файл не соответствует типу WEBP' });
            if (mimeType === 'application/pdf' && fileData.subarray(0, 5).toString() !== '%PDF-') return res.status(400).json({ error: 'Файл не соответствует типу PDF' });
            if (mimeType === 'audio/mp4' && (fileData.length < 12 || fileData.subarray(4, 8).toString() !== 'ftyp')) return res.status(400).json({ error: 'Файл не соответствует аудиоформату M4A' });

            await conn.beginTransaction();
            const [attachment] = await conn.query(
                'INSERT INTO spher_attachments (chat_id, uploader_id, file_name, mime_type, file_size, file_data) VALUES (?, ?, ?, ?, ?, ?)',
                [chatId, user.user_id, fileName || 'attachment', mimeType, fileData.length, fileData]
            );
            const messageType = mimeType.startsWith('image/') ? 'photo' : mimeType.startsWith('audio/') ? 'voice' : 'document';
            const label = messageType === 'photo' ? '[Фото]' : messageType === 'voice' ? '[Голосовое сообщение]' : '[Документ]';
            const [message] = await conn.query(
                'INSERT INTO spher_messages (chat_id, sender_id, body, attachment_id, message_type) VALUES (?, ?, ?, ?, ?)',
                [chatId, user.user_id, label, attachment.insertId, messageType]
            );
            await conn.commit();
            res.status(201).json({
                success: true,
                message: {
                    id: String(message.insertId),
                    chat_id: chatId,
                    sender_id: String(user.user_id),
                    body: label,
                    message_type: messageType,
                    attachment: { id: String(attachment.insertId), file_name: fileName, mime_type: mimeType, file_size: fileData.length }
                }
            });
        } catch (error) {
            if (conn) { try { await conn.rollback(); } catch (_) {} }
            console.error('Spher attachment upload error:', error);
            res.status(500).json({ error: 'Не удалось загрузить файл' });
        } finally {
            if (conn) conn.release();
        }
    });

    app.get('/api/chats/:chatId/attachments/:attachmentId', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const chatId = String(req.params.chatId || '');
            const attachmentId = String(req.params.attachmentId || '');
            if (!/^\d+$/.test(chatId) || !/^\d+$/.test(attachmentId)) return res.status(400).json({ error: 'Некорректный ID файла' });
            if (!await requireMembership(chatId, user.user_id)) return res.status(403).json({ error: 'Нет доступа к этому чату' });
            const [rows] = await pool.query(
                'SELECT file_name, mime_type, file_size, file_data FROM spher_attachments WHERE id = ? AND chat_id = ? LIMIT 1',
                [attachmentId, chatId]
            );
            if (!rows.length) return res.status(404).json({ error: 'Файл не найден' });
            res.setHeader('Content-Type', rows[0].mime_type);
            res.setHeader('Content-Length', rows[0].file_size);
            res.setHeader('Content-Disposition', "inline; filename*=UTF-8''" + encodeURIComponent(rows[0].file_name));
            res.setHeader('X-Content-Type-Options', 'nosniff');
            res.setHeader('Cache-Control', 'private, no-store');
            res.send(rows[0].file_data);
        } catch (error) {
            console.error('Spher attachment download error:', error);
            res.status(500).json({ error: 'Не удалось получить файл' });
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
            let where = 'm.chat_id = ?';
            if (before && /^\d+$/.test(before)) {
                where += ' AND m.id < ?';
                params.push(before);
            }
            params.push(limit);
            const [items] = await pool.query(
                `SELECT m.id, m.chat_id, m.sender_id, m.body, m.message_type, m.attachment_id, m.created_at,
                        a.file_name AS attachment_file_name, a.mime_type AS attachment_mime_type, a.file_size AS attachment_file_size
                 FROM spher_messages m
                 LEFT JOIN spher_attachments a ON a.id = m.attachment_id
                 WHERE ${where}
                 ORDER BY m.id DESC LIMIT ?`,
                params
            );
            res.json({ success: true, items: items.reverse() });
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

    // Group/channel membership management. All operations require current membership.
    app.get('/api/chats/:chatId/members', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const chatId = String(req.params.chatId || '');
            if (!/^\d+$/.test(chatId)) return res.status(400).json({ error: 'Некорректный ID чата' });
            const membership = await requireMembership(chatId, user.user_id);
            if (!membership) return res.status(403).json({ error: 'Нет доступа к этому чату' });
            const [items] = await pool.query(
                `SELECT m.user_id, m.role, m.joined_at,
                        CONCAT('+', COALESCE(a.admin_number, a.spher_number)) AS spher_number,
                        a.telegram_username AS username
                 FROM spher_chat_members m
                 JOIN spher_accounts a ON a.user_id = m.user_id
                 WHERE m.chat_id = ?
                 ORDER BY FIELD(m.role, 'owner', 'admin', 'member'), m.joined_at ASC
                 LIMIT 100`,
                [chatId]
            );
            res.json({ success: true, my_role: membership.role, my_user_id: String(user.user_id), items });
        } catch (error) {
            console.error('Spher chat members list error:', error);
            res.status(500).json({ error: 'Не удалось загрузить участников' });
        }
    });

    app.post('/api/chats/:chatId/members', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const chatId = String(req.params.chatId || '');
            if (!/^\d+$/.test(chatId)) return res.status(400).json({ error: 'Некорректный ID чата' });
            const membership = await requireMembership(chatId, user.user_id);
            if (!membership) return res.status(403).json({ error: 'Нет доступа к этому чату' });
            if (!['owner', 'admin'].includes(membership.role)) return res.status(403).json({ error: 'Добавлять участников могут только администраторы' });
            const number = String(req.body?.spher_number || '').replace(/^\\+/, '').trim();
            if (!/^\\d{9,15}$/.test(number)) return res.status(400).json({ error: 'Укажи корректный номер Spher' });
            const [chats] = await pool.query('SELECT chat_type FROM spher_chats WHERE id = ? LIMIT 1', [chatId]);
            if (!chats.length || chats[0].chat_type === 'direct') return res.status(400).json({ error: 'Участников можно добавлять только в группы и каналы' });
            const [accounts] = await pool.query(
                'SELECT user_id FROM spher_accounts WHERE spher_number = ? OR admin_number = ? LIMIT 1',
                [number, number]
            );
            if (!accounts.length) return res.status(404).json({ error: 'Пользователь Spher не найден' });
            const targetId = String(accounts[0].user_id);
            const [existing] = await pool.query('SELECT user_id FROM spher_chat_members WHERE chat_id = ? AND user_id = ? LIMIT 1', [chatId, targetId]);
            if (existing.length) return res.status(409).json({ error: 'Пользователь уже состоит в чате' });
            const [countRows] = await pool.query('SELECT COUNT(*) AS total FROM spher_chat_members WHERE chat_id = ?', [chatId]);
            if (Number(countRows[0].total) >= 100) return res.status(400).json({ error: 'Достигнут лимит в 100 участников' });
            await pool.query('INSERT INTO spher_chat_members (chat_id, user_id, role) VALUES (?, ?, ?)', [chatId, targetId, 'member']);
            res.status(201).json({ success: true, user_id: targetId });
        } catch (error) {
            console.error('Spher chat member add error:', error);
            res.status(500).json({ error: 'Не удалось добавить участника' });
        }
    });

    app.post('/api/chats/:chatId/members/:memberId/role', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const chatId = String(req.params.chatId || '');
            const memberId = String(req.params.memberId || '');
            const role = String(req.body?.role || '');
            if (!/^\d+$/.test(chatId) || !/^\d+$/.test(memberId)) return res.status(400).json({ error: 'Некорректный ID' });
            if (!['admin', 'member'].includes(role)) return res.status(400).json({ error: 'Недопустимая роль' });
            const membership = await requireMembership(chatId, user.user_id);
            if (!membership) return res.status(403).json({ error: 'Нет доступа к этому чату' });
            if (membership.role !== 'owner') return res.status(403).json({ error: 'Назначать администраторов может только создатель' });
            const [target] = await pool.query('SELECT role FROM spher_chat_members WHERE chat_id = ? AND user_id = ? LIMIT 1', [chatId, memberId]);
            if (!target.length) return res.status(404).json({ error: 'Участник не найден' });
            if (target[0].role === 'owner') return res.status(400).json({ error: 'Нельзя изменить роль создателя' });
            await pool.query('UPDATE spher_chat_members SET role = ? WHERE chat_id = ? AND user_id = ?', [role, chatId, memberId]);
            res.json({ success: true, user_id: memberId, role });
        } catch (error) {
            console.error('Spher chat member role error:', error);
            res.status(500).json({ error: 'Не удалось изменить роль' });
        }
    });

    app.delete('/api/chats/:chatId/members/:memberId', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const chatId = String(req.params.chatId || '');
            const memberId = String(req.params.memberId || '');
            if (!/^\d+$/.test(chatId) || !/^\d+$/.test(memberId)) return res.status(400).json({ error: 'Некорректный ID' });
            const membership = await requireMembership(chatId, user.user_id);
            if (!membership) return res.status(403).json({ error: 'Нет доступа к этому чату' });
            const isSelf = String(user.user_id) === memberId;
            const [target] = await pool.query('SELECT role FROM spher_chat_members WHERE chat_id = ? AND user_id = ? LIMIT 1', [chatId, memberId]);
            if (!target.length) return res.status(404).json({ error: 'Участник не найден' });
            if (target[0].role === 'owner') return res.status(400).json({ error: 'Создатель не может покинуть чат до передачи прав' });
            if (!isSelf) {
                if (membership.role === 'member') return res.status(403).json({ error: 'Недостаточно прав' });
                if (membership.role === 'admin' && target[0].role !== 'member') return res.status(403).json({ error: 'Администратор может удалить только участника' });
            }
            await pool.query('DELETE FROM spher_chat_members WHERE chat_id = ? AND user_id = ?', [chatId, memberId]);
            res.json({ success: true, left: isSelf });
        } catch (error) {
            console.error('Spher chat member remove error:', error);
            res.status(500).json({ error: 'Не удалось удалить участника' });
        }
    });

    // Contacts are private to each Spher account; only public Spher numbers are exposed.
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
                `SELECT a.user_id, CONCAT('+', COALESCE(a.admin_number, a.spher_number)) AS spher_number,
                        a.telegram_username AS username, c.created_at
                 FROM spher_contacts c
                 JOIN spher_accounts a ON a.user_id = c.contact_user_id
                 WHERE c.owner_user_id = ?
                 ORDER BY c.created_at DESC
                 LIMIT 500`,
                [user.user_id]
            );
            res.json({ success: true, items });
        } catch (error) {
            console.error('Spher contacts list error:', error);
            res.status(500).json({ error: 'Не удалось загрузить контакты' });
        }
    });

    app.post('/api/contacts', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const number = String(req.body?.spher_number || '').replace(/^\\+/, '').trim();
            if (!/^\\d{9,15}$/.test(number)) {
                return res.status(400).json({ error: 'Укажи корректный номер Spher' });
            }
            const [accounts] = await pool.query(
                'SELECT user_id, COALESCE(admin_number, spher_number) AS display_number FROM spher_accounts WHERE spher_number = ? OR admin_number = ? LIMIT 1',
                [number, number]
            );
            if (!accounts.length) return res.status(404).json({ error: 'Пользователь Spher не найден' });
            const contactId = Number(accounts[0].user_id);
            if (contactId === Number(user.user_id)) {
                return res.status(400).json({ error: 'Нельзя добавить себя в контакты' });
            }
            await pool.query(
                'INSERT IGNORE INTO spher_contacts (owner_user_id, contact_user_id) VALUES (?, ?)',
                [user.user_id, contactId]
            );
            res.status(200).json({
                success: true,
                contact: { spher_number: '+' + String(accounts[0].display_number) }
            });
        } catch (error) {
            console.error('Spher contact add error:', error);
            res.status(500).json({ error: 'Не удалось добавить контакт' });
        }
    });

    app.delete('/api/contacts/:contactUserId', async (req, res) => {
        try {
            const user = await authenticatedUser(req, res);
            if (!user) return;
            const contactId = String(req.params.contactUserId || '');
            if (!/^\d+$/.test(contactId)) {
                return res.status(400).json({ error: 'Некорректный ID контакта' });
            }
            await pool.query(
                'DELETE FROM spher_contacts WHERE owner_user_id = ? AND contact_user_id = ?',
                [user.user_id, contactId]
            );
            res.json({ success: true });
        } catch (error) {
            console.error('Spher contact delete error:', error);
            res.status(500).json({ error: 'Не удалось удалить контакт' });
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

    console.log('Spher native chat API ready');
};
