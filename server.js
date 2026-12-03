const express = require('express');
const mysql = require('mysql2/promise');
const cors = require('cors');

const app = express();
app.use(express.json({ limit: '12mb' }));
app.use(cors());

// Секретный ключ админа (можешь поменять на свой или задать в Render как ADMIN_SECRET)
const ADMIN_SECRET = process.env.ADMIN_SECRET || 'spher777';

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
        
        if (secret !== ADMIN_SECRET) {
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
async function loadGifts(){if(!secret())return;const r=await fetch('/api/admin/nfts',{headers:{'x-admin-secret':secret()}});const d=await r.json();if(!r.ok){el('items').textContent=d.error||'Ошибка загрузки';return}el('items').innerHTML=d.items.map(x=>'<div class="item"><b>#'+x.id+' '+escapeHtml(x.name)+'</b><br><small>'+escapeHtml(x.issued_by)+' · '+escapeHtml(x.created_at||'')+'</small><p>'+escapeHtml(x.description||'')+'</p><button onclick="deleteGift('+x.id+')">Удалить</button></div>').join('')||'Пока нет NFT'}
function escapeHtml(v){return String(v).replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]))}
async function deleteGift(id){if(!confirm('Удалить NFT #'+id+'?'))return;const r=await fetch('/api/admin/nfts/'+id,{method:'DELETE',headers:{'x-admin-secret':secret()}});const d=await r.json();el('msg').textContent=r.ok?'NFT удалён':(d.error||'Ошибка');await loadGifts()}
el('secret').addEventListener('change',loadGifts);
</script></html>`);
});

// NFT metadata and protected administration API.
function isAdmin(req) {
    const supplied = req.get('x-admin-secret') || req.body?.secret;
    return Boolean(ADMIN_SECRET && supplied && supplied === ADMIN_SECRET);
}
app.get('/api/admin/nfts', async (req, res) => {
    if (!isAdmin(req)) return res.status(403).json({ error: 'Доступ запрещён' });
    try {
        const [items] = await pool.query('SELECT id, name, description, issued_by, created_at, image_mime, animation_mime FROM spher_nft_gifts ORDER BY id DESC');
        res.json({ items: items.map(x => ({ ...x, image_url: '/api/nft/' + x.id + '/image', animation_url: x.animation_mime ? '/api/nft/' + x.id + '/animation' : null })) });
    } catch (err) {
        console.error(err); res.status(500).json({ error: 'Ошибка базы данных' });
    }
});
app.post('/api/admin/nfts', async (req, res) => {
    if (!isAdmin(req)) return res.status(403).json({ error: 'Доступ запрещён' });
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
    if (!isAdmin(req)) return res.status(403).json({ error: 'Доступ запрещён' });
    try {
        await pool.query('DELETE FROM spher_nft_gifts WHERE id = ?', [req.params.id]);
        res.json({ success: true });
    } catch (err) {
        console.error(err); res.status(500).json({ error: 'Не удалось удалить NFT' });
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

const PORT = process.env.PORT || 3000;
app.listen(PORT, () => {
    console.log(`Spher Backend is running on port ${PORT}`);
});
