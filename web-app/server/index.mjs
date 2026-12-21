import express from 'express';
import cors from 'cors';
import multer from 'multer';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const DATA_DIR = path.resolve(__dirname, '../data');
const XML_DIR = path.join(DATA_DIR, 'xml');
const UPLOADS_DIR = path.join(DATA_DIR, 'uploads');
const LIBRARY_FILE = path.join(DATA_DIR, 'library.json');

fs.mkdirSync(XML_DIR, { recursive: true });
fs.mkdirSync(UPLOADS_DIR, { recursive: true });

const DEFAULT_LIBRARY = [
  {
    id: 'vid_bbb_001',
    title: 'Big Buck Bunny — عرض تجريبي للتخطي التلقائي',
    sourceType: 'mp4',
    sourceUrl: 'https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4',
    duration: 596.47,
    thumbnail: 'https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/images/BigBuckBunny.jpg',
    description: 'فيلم رسوم متحركة مفتوح المصدر جاهز لاختبار التخطي التلقائي للمقدمة والإعلانات والتمويه وكتم الصوت.',
    createdAt: '2026-12-21T10:00:00Z',
    updatedAt: '2026-12-21T10:00:00Z',
    settings: {
      defaultAction: 'skip',
      smoothTransitionMs: 180,
      showSkipNotification: true,
    },
    intervals: [
      {
        id: 'int_intro_1',
        start: 5,
        end: 18.5,
        category: 'intro',
        action: 'skip',
        label: 'مقدمة الشارة الافتتاحية',
        severity: 'low',
        enabled: true,
      },
      {
        id: 'int_ad_2',
        start: 35,
        end: 48,
        category: 'ad',
        action: 'skip',
        label: 'فاصل إعلاني تجريبي',
        severity: 'medium',
        enabled: true,
      },
      {
        id: 'int_sensitive_3',
        start: 75,
        end: 86,
        category: 'sensitive',
        action: 'blur',
        label: 'مشهد يتطلب تمويه بصري',
        severity: 'high',
        enabled: true,
      },
      {
        id: 'int_profanity_4',
        start: 110,
        end: 118,
        category: 'profanity',
        action: 'mute',
        label: 'مقطع صوتي مكتوم تلقائياً',
        severity: 'medium',
        enabled: true,
      },
    ],
  },
  {
    id: 'vid_sintel_002',
    title: 'Sintel — بث مباشر MP4 مع فترات تخطي',
    sourceType: 'mp4',
    sourceUrl: 'https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/Sintel.mp4',
    duration: 888,
    thumbnail: 'https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/images/Sintel.jpg',
    description: 'فيلم سينمائي قصير من استوديو Blender يوضح تخطي مشاهد العنف والشارات الختامية.',
    createdAt: '2026-12-21T10:05:00Z',
    updatedAt: '2026-12-21T10:05:00Z',
    settings: {
      defaultAction: 'skip',
      smoothTransitionMs: 180,
      showSkipNotification: true,
    },
    intervals: [
      {
        id: 'int_sintel_1',
        start: 10,
        end: 24,
        category: 'intro',
        action: 'skip',
        label: 'شارة البداية',
        severity: 'low',
        enabled: true,
      },
      {
        id: 'int_sintel_2',
        start: 92,
        end: 108,
        category: 'violence',
        action: 'skip',
        label: 'مشهد قتال غير مرغوب',
        severity: 'high',
        enabled: true,
      },
    ],
  },
  {
    id: 'vid_hls_003',
    title: 'بث HLS متكيف (.m3u8) — اختبار البث السحابي',
    sourceType: 'hls',
    sourceUrl: 'https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8',
    duration: 634,
    thumbnail: 'https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/images/TearsOfSteel.jpg',
    description: 'مثال لبث HLS سحابي متكيف الجودة مع ملف XML لتجاوز الإعلانات تلقائياً.',
    createdAt: '2026-12-21T10:10:00Z',
    updatedAt: '2026-12-21T10:10:00Z',
    settings: {
      defaultAction: 'skip',
      smoothTransitionMs: 180,
      showSkipNotification: true,
    },
    intervals: [
      {
        id: 'int_hls_1',
        start: 8,
        end: 20,
        category: 'ad',
        action: 'skip',
        label: 'إعلان بداية البث',
        severity: 'medium',
        enabled: true,
      },
    ],
  },
];

function escapeXml(value = '') {
  return String(value)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&apos;');
}

function buildSafeSkipXml(item) {
  const settings = item.settings || {
    defaultAction: 'skip',
    smoothTransitionMs: 180,
    showSkipNotification: true,
  };
  const intervalsXml = (item.intervals || [])
    .map(
      (iv) => `    <interval id="${escapeXml(iv.id)}" enabled="${iv.enabled !== false}">
      <start>${Number(iv.start).toFixed(3)}</start>
      <end>${Number(iv.end).toFixed(3)}</end>
      <category>${escapeXml(iv.category || 'custom')}</category>
      <action>${escapeXml(iv.action || 'skip')}</action>
      <label>${escapeXml(iv.label || '')}</label>
      <severity>${escapeXml(iv.severity || 'medium')}</severity>
    </interval>`
    )
    .join('\n');

  return `<?xml version="1.0" encoding="UTF-8"?>
<safeskip version="1.0" xmlns="https://safeskip.app/schema/v1" createdAt="${escapeXml(item.createdAt || new Date().toISOString())}" updatedAt="${escapeXml(item.updatedAt || new Date().toISOString())}">
  <video>
    <id>${escapeXml(item.id)}</id>
    <title>${escapeXml(item.title)}</title>
    <source type="${escapeXml(item.sourceType || 'mp4')}">${escapeXml(item.sourceUrl || '')}</source>
    <duration>${Number(item.duration || 0).toFixed(2)}</duration>
    <thumbnail>${escapeXml(item.thumbnail || '')}</thumbnail>
    <description>${escapeXml(item.description || '')}</description>
  </video>
  <settings>
    <defaultAction>${escapeXml(settings.defaultAction || 'skip')}</defaultAction>
    <smoothTransitionMs>${Number(settings.smoothTransitionMs ?? 180)}</smoothTransitionMs>
    <showSkipNotification>${settings.showSkipNotification !== false}</showSkipNotification>
  </settings>
  <intervals>
${intervalsXml}
  </intervals>
</safeskip>
`;
}

function loadLibrary() {
  if (!fs.existsSync(LIBRARY_FILE)) {
    saveLibrary(DEFAULT_LIBRARY);
    return DEFAULT_LIBRARY;
  }
  try {
    return JSON.parse(fs.readFileSync(LIBRARY_FILE, 'utf-8'));
  } catch {
    return DEFAULT_LIBRARY;
  }
}

function saveLibrary(items) {
  fs.writeFileSync(LIBRARY_FILE, JSON.stringify(items, null, 2), 'utf-8');
  for (const item of items) {
    const safeId = item.id.replace(/[^a-zA-Z0-9_-]/g, '_');
    fs.writeFileSync(path.join(XML_DIR, `${safeId}.xml`), buildSafeSkipXml(item), 'utf-8');
  }
}

// Seed initial library & XML files on startup
loadLibrary();

const app = express();
app.use(cors());
app.use(express.json({ limit: '5mb' }));
app.use(express.text({ type: ['application/xml', 'text/xml'], limit: '2mb' }));

const storage = multer.diskStorage({
  destination: (_req, _file, cb) => cb(null, UPLOADS_DIR),
  filename: (_req, file, cb) => {
    const ext = path.extname(file.originalname) || '.mp4';
    const base = path.basename(file.originalname, ext).replace(/[^a-zA-Z0-9_-]/g, '_').slice(0, 40);
    cb(null, `${Date.now()}_${base}${ext}`);
  },
});
const upload = multer({ storage });

app.get('/api/health', (_req, res) => {
  res.json({ status: 'ok', service: 'safeskip-library-api', version: '1.0.0' });
});

app.get('/api/library', (_req, res) => {
  res.json({ items: loadLibrary() });
});

app.get('/api/library/:id', (req, res) => {
  const item = loadLibrary().find((v) => v.id === req.params.id);
  if (!item) return res.status(404).json({ error: 'الفيديو غير موجود' });
  res.json(item);
});

app.post('/api/library', (req, res) => {
  const payload = req.body;
  if (!payload || !payload.title) {
    return res.status(400).json({ error: 'عنوان الفيديو مطلوب' });
  }
  const items = loadLibrary();
  const now = new Date().toISOString();
  const id = payload.id || `vid_${Date.now()}`;
  const existingIdx = items.findIndex((v) => v.id === id);

  const record = {
    id,
    title: payload.title,
    sourceType: payload.sourceType || 'mp4',
    sourceUrl: payload.sourceUrl || '',
    duration: Number(payload.duration || 0),
    thumbnail: payload.thumbnail || '',
    description: payload.description || '',
    createdAt: existingIdx >= 0 ? items[existingIdx].createdAt : now,
    updatedAt: now,
    settings: payload.settings || {
      defaultAction: 'skip',
      smoothTransitionMs: 180,
      showSkipNotification: true,
    },
    intervals: Array.isArray(payload.intervals) ? payload.intervals : [],
  };

  if (existingIdx >= 0) {
    items[existingIdx] = record;
  } else {
    items.unshift(record);
  }
  saveLibrary(items);
  res.status(existingIdx >= 0 ? 200 : 201).json(record);
});

app.delete('/api/library/:id', (req, res) => {
  const items = loadLibrary();
  const filtered = items.filter((v) => v.id !== req.params.id);
  if (filtered.length === items.length) {
    return res.status(404).json({ error: 'الفيديو غير موجود' });
  }
  saveLibrary(filtered);
  const safeId = req.params.id.replace(/[^a-zA-Z0-9_-]/g, '_');
  const xmlPath = path.join(XML_DIR, `${safeId}.xml`);
  if (fs.existsSync(xmlPath)) fs.unlinkSync(xmlPath);
  res.json({ deleted: true, id: req.params.id });
});

app.get('/api/library/:id/xml', (req, res) => {
  const item = loadLibrary().find((v) => v.id === req.params.id);
  if (!item) return res.status(404).send('Not Found');
  const xml = buildSafeSkipXml(item);
  res.setHeader('Content-Type', 'application/xml; charset=utf-8');
  res.setHeader('Content-Disposition', `inline; filename="${item.id}.xml"`);
  res.send(xml);
});

app.post('/api/upload', upload.single('video'), (req, res) => {
  if (!req.file) {
    return res.status(400).json({ error: 'لم يتم إرفاق ملف فيديو' });
  }
  res.status(201).json({
    filename: req.file.filename,
    originalName: req.file.originalname,
    size: req.file.size,
    streamUrl: `/api/stream/${encodeURIComponent(req.file.filename)}`,
  });
});

app.get('/api/stream/:filename', (req, res) => {
  const safeName = path.basename(req.params.filename);
  const filePath = path.join(UPLOADS_DIR, safeName);
  if (!fs.existsSync(filePath)) {
    return res.status(404).json({ error: 'ملف الفيديو غير موجود' });
  }
  const stat = fs.statSync(filePath);
  const fileSize = stat.size;
  const range = req.headers.range;
  const ext = path.extname(safeName).toLowerCase();
  const mime =
    ext === '.webm' ? 'video/webm' : ext === '.ogg' ? 'video/ogg' : ext === '.mov' ? 'video/quicktime' : 'video/mp4';

  if (range) {
    const [startStr, endStr] = range.replace(/bytes=/, '').split('-');
    const start = parseInt(startStr, 10);
    const end = endStr ? parseInt(endStr, 10) : fileSize - 1;
    const chunkSize = end - start + 1;
    res.writeHead(206, {
      'Content-Range': `bytes ${start}-${end}/${fileSize}`,
      'Accept-Ranges': 'bytes',
      'Content-Length': chunkSize,
      'Content-Type': mime,
    });
    fs.createReadStream(filePath, { start, end }).pipe(res);
  } else {
    res.writeHead(200, {
      'Content-Length': fileSize,
      'Content-Type': mime,
      'Accept-Ranges': 'bytes',
    });
    fs.createReadStream(filePath).pipe(res);
  }
});

const PORT = process.env.PORT || 4100;
app.listen(PORT, '0.0.0.0', () => {
  console.log(`SafeSkip Library API listening on http://localhost:${PORT}`);
});
