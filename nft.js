const express = require('express');
const crypto = require('crypto');

function createNftRouter({ getPool, adminSecret }) {
  const router = express.Router();
  function requireAdmin(req, res, next) {
    if (!adminSecret) return res.status(503).json({ error: 'ADMIN_SECRET is not configured' });
    const supplied = Buffer.from(req.get('x-admin-secret') || '');
    const expected = Buffer.from(adminSecret);
    if (supplied.length !== expected.length || !crypto.timingSafeEqual(supplied, expected)) return res.status(403).json({ error: 'Неверный ключ администратора' });
    next();
  }
  const validId = value => /^\d{1,20}$/.test(String(value ?? ''));
  const validMedia = (value, allowed) => {
    if (value == null || value === '') return null;
    if (typeof value !== 'string' || value.length > 13 * 1024 * 1024) return false;
    const match = value.match(/^data:([a-zA-Z0-9.+-]+\/[a-zA-Z0-9.+-]+);base64,([A-Za-z0-9+/=]+)$/);
    if (!match || !allowed.includes(match[1])) return false;
    return { mime: match[1], data: value };
  };

  router.get('/collections', requireAdmin, async (req, res) => {
    try {
      const [rows] = await getPool().query(
        'SELECT c.*, (SELECT COUNT(*) FROM spher_nft_instances i WHERE i.collection_id=c.id) AS minted_count, (SELECT COUNT(*) FROM spher_nft_instances i WHERE i.collection_id=c.id AND i.status="listed") AS market_count FROM spher_nft_collections c ORDER BY c.created_at DESC'
      );
      res.json({ collections: rows });
    } catch (err) {
      console.error('NFT collections lookup failed:', err.message);
      res.status(500).json({ error: 'Не удалось загрузить NFT-коллекции' });
    }
  });

  router.post('/collections', requireAdmin, async (req, res) => {
    const body = req.body || {};
    const name = typeof body.name === 'string' ? body.name.trim() : '';
    const description = typeof body.description === 'string' ? body.description.trim() : '';
    const creator = typeof body.creator_name === 'string' ? body.creator_name.trim() : '';
    const supply = Number(body.total_supply);
    const rarity = typeof body.rarity === 'string' ? body.rarity.trim() : '';
    const releaseDate = body.release_date;
    const priceStars = body.price_stars == null || body.price_stars === '' ? null : Number(body.price_stars);
    const image = validMedia(body.image_data, ['image/png', 'image/jpeg', 'image/webp', 'image/gif']);
    const animation = validMedia(body.animation_data, ['image/gif', 'video/mp4', 'video/webm']);
    if (!name || name.length > 100) return res.status(400).json({ error: 'Название обязательно (до 100 символов)' });
    if (description.length > 2000) return res.status(400).json({ error: 'Описание слишком длинное (максимум 2000 символов)' });
    if (!creator || creator.length > 120) return res.status(400).json({ error: 'Укажи автора или коллекционера' });
    if (!Number.isSafeInteger(supply) || supply < 1 || supply > 100000) return res.status(400).json({ error: 'Тираж должен быть от 1 до 100000' });
    if (!rarity || rarity.length > 40) return res.status(400).json({ error: 'Укажи редкость NFT' });
    if (!/^\d{4}-\d{2}-\d{2}$/.test(String(releaseDate || ''))) return res.status(400).json({ error: 'Укажи дату выпуска' });
    if (priceStars !== null && (!Number.isSafeInteger(priceStars) || priceStars < 0)) return res.status(400).json({ error: 'Цена должна быть целым числом Spher Stars' });
    if (image === false) return res.status(400).json({ error: 'Изображение: PNG, JPG, WebP или GIF; файл должен быть не больше 9 МБ' });
    if (animation === false) return res.status(400).json({ error: 'Анимация: GIF, MP4 или WebM; файл должен быть не больше 9 МБ' });
    try {
      const [result] = await getPool().query(
        'INSERT INTO spher_nft_collections (name, description, creator_name, total_supply, rarity, release_date, image_data, image_mime, animation_data, animation_mime, marketplace_enabled, price_stars) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
        [name, description, creator, supply, rarity, releaseDate, image?.data || null, image?.mime || null, animation?.data || null, animation?.mime || null, body.marketplace_enabled ? 1 : 0, priceStars]
      );
      res.status(201).json({ success: true, collection_id: result.insertId });
    } catch (err) {
      console.error('NFT collection create failed:', err.message);
      res.status(500).json({ error: 'Не удалось создать NFT-коллекцию' });
    }
  });

  router.post('/collections/:id/mint', requireAdmin, async (req, res) => {
    const collectionId = Number(req.params.id);
    const quantity = Number(req.body?.quantity ?? 1);
    const ownerId = req.body?.owner_user_id == null || req.body.owner_user_id === '' ? null : String(req.body.owner_user_id);
    if (!Number.isSafeInteger(collectionId) || collectionId < 1) return res.status(400).json({ error: 'Некорректная коллекция' });
    if (!Number.isSafeInteger(quantity) || quantity < 1 || quantity > 100) return res.status(400).json({ error: 'За один выпуск можно создать от 1 до 100 экземпляров' });
    if (ownerId !== null && !validId(ownerId)) return res.status(400).json({ error: 'Некорректный ID владельца' });
    const pool = getPool();
    const connection = await pool.getConnection();
    try {
      await connection.beginTransaction();
      const [collections] = await connection.query('SELECT id, total_supply, marketplace_enabled FROM spher_nft_collections WHERE id = ? FOR UPDATE', [collectionId]);
      if (!collections.length) {
        await connection.rollback();
        return res.status(404).json({ error: 'NFT-коллекция не найдена' });
      }
      const [countRows] = await connection.query('SELECT COUNT(*) AS minted FROM spher_nft_instances WHERE collection_id = ?', [collectionId]);
      const alreadyMinted = Number(countRows[0].minted);
      if (alreadyMinted + quantity > Number(collections[0].total_supply)) {
        await connection.rollback();
        return res.status(409).json({ error: 'Недостаточно экземпляров: осталось ' + (Number(collections[0].total_supply) - alreadyMinted) });
      }
      const issued = [];
      for (let offset = 1; offset <= quantity; offset++) {
        const serial = alreadyMinted + offset;
        const status = ownerId !== null ? 'owned' : (collections[0].marketplace_enabled ? 'listed' : 'unassigned');
        const [insert] = await connection.query('INSERT INTO spher_nft_instances (collection_id, serial_number, owner_user_id, status) VALUES (?, ?, ?, ?)', [collectionId, serial, ownerId, status]);
        await connection.query('INSERT INTO spher_nft_history (instance_id, action, from_user_id, to_user_id, actor) VALUES (?, "minted", NULL, ?, "admin")', [insert.insertId, ownerId]);
        issued.push({ instance_id: insert.insertId, serial_number: serial });
      }
      await connection.commit();
      res.status(201).json({ success: true, issued });
    } catch (err) {
      await connection.rollback();
      console.error('NFT mint failed:', err.message);
      res.status(500).json({ error: 'Не удалось выпустить экземпляры NFT' });
    } finally {
      connection.release();
    }
  });

  router.post('/collections/:id/instances/:instanceId/transfer', requireAdmin, async (req, res) => {
    const collectionId = Number(req.params.id);
    const instanceId = Number(req.params.instanceId);
    const newOwner = req.body?.owner_user_id == null || req.body.owner_user_id === '' ? null : String(req.body.owner_user_id);
    if (!Number.isSafeInteger(collectionId) || collectionId < 1 || !Number.isSafeInteger(instanceId) || instanceId < 1) return res.status(400).json({ error: 'Некорректный NFT-экземпляр' });
    if (newOwner !== null && !validId(newOwner)) return res.status(400).json({ error: 'Некорректный ID владельца' });
    const connection = await getPool().getConnection();
    try {
      await connection.beginTransaction();
      const [rows] = await connection.query(
        'SELECT i.id, i.owner_user_id, c.marketplace_enabled FROM spher_nft_instances i JOIN spher_nft_collections c ON c.id=i.collection_id WHERE i.id=? AND i.collection_id=? FOR UPDATE',
        [instanceId, collectionId]
      );
      if (!rows.length) {
        await connection.rollback();
        return res.status(404).json({ error: 'Экземпляр NFT не найден' });
      }
      const oldOwner = rows[0].owner_user_id == null ? null : String(rows[0].owner_user_id);
      const status = newOwner !== null ? 'owned' : (rows[0].marketplace_enabled ? 'listed' : 'unassigned');
      await connection.query('UPDATE spher_nft_instances SET owner_user_id=?, status=? WHERE id=?', [newOwner, status, instanceId]);
      await connection.query(
        'INSERT INTO spher_nft_history (instance_id, action, from_user_id, to_user_id, actor) VALUES (?, ?, ?, ?, "admin")',
        [instanceId, newOwner === null ? 'listed' : (oldOwner === null ? 'assigned' : 'transferred'), oldOwner, newOwner]
      );
      await connection.commit();
      res.json({ success: true, owner_user_id: newOwner, status });
    } catch (err) {
      await connection.rollback();
      console.error('NFT owner update failed:', err.message);
      res.status(500).json({ error: 'Не удалось обновить владельца NFT' });
    } finally {
      connection.release();
    }
  });

  router.get('/collections/:id/history', requireAdmin, async (req, res) => {
    const id = Number(req.params.id);
    if (!Number.isSafeInteger(id) || id < 1) return res.status(400).json({ error: 'Некорректная коллекция' });
    try {
      const [rows] = await getPool().query(
        'SELECT i.id AS instance_id, i.serial_number, i.owner_user_id, i.status, h.action, h.from_user_id, h.to_user_id, h.actor, h.created_at AS event_at FROM spher_nft_instances i LEFT JOIN spher_nft_history h ON h.instance_id=i.id WHERE i.collection_id=? ORDER BY i.serial_number ASC, h.created_at ASC',
        [id]
      );
      res.json({ history: rows });
    } catch (err) {
      console.error('NFT history lookup failed:', err.message);
      res.status(500).json({ error: 'Не удалось загрузить историю NFT' });
    }
  });

  router.get('/market', async (req, res) => {
    try {
      const [rows] = await getPool().query(
        'SELECT c.id AS collection_id, c.name, c.description, c.creator_name, c.rarity, c.release_date, c.price_stars, c.image_data, c.image_mime, i.id AS instance_id, i.serial_number FROM spher_nft_collections c JOIN spher_nft_instances i ON i.collection_id=c.id WHERE c.marketplace_enabled=1 AND i.status="listed" ORDER BY c.created_at DESC, i.serial_number ASC'
      );
      res.json({ items: rows });
    } catch (err) {
      console.error('NFT marketplace lookup failed:', err.message);
      res.status(500).json({ error: 'Не удалось загрузить маркет NFT' });
    }
  });
  return router;
}
module.exports = { createNftRouter };
