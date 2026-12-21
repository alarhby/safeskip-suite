import type {
  Severity,
  SkipAction,
  SkipCategory,
  SkipInterval,
  SourceType,
  VideoProject,
} from '../types/safeskip';

function escapeXml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&apos;');
}

export function formatTimecode(seconds: number, includeMs = false): string {
  if (!Number.isFinite(seconds) || seconds < 0) return includeMs ? '00:00.0' : '00:00';
  const hrs = Math.floor(seconds / 3600);
  const mins = Math.floor((seconds % 3600) / 60);
  const secs = Math.floor(seconds % 60);
  const tenths = Math.floor((seconds % 1) * 10);

  const mm = String(mins).padStart(2, '0');
  const ss = String(secs).padStart(2, '0');
  const base = hrs > 0 ? `${String(hrs).padStart(2, '0')}:${mm}:${ss}` : `${mm}:${ss}`;
  return includeMs ? `${base}.${tenths}` : base;
}

export function parseTimecode(input: string): number | null {
  const clean = input.trim();
  if (!clean) return null;
  if (/^\d+(\.\d+)?$/.test(clean)) return parseFloat(clean);

  const parts = clean.split(':').map((p) => Number(p));
  if (parts.some((n) => Number.isNaN(n) || n < 0)) return null;
  if (parts.length === 2) return parts[0] * 60 + parts[1];
  if (parts.length === 3) return parts[0] * 3600 + parts[1] * 60 + parts[2];
  return null;
}

export function serializeToSafeSkipXml(project: VideoProject): string {
  const now = new Date().toISOString();
  const sorted = [...project.intervals].sort((a, b) => a.start - b.start);

  const intervalsXml = sorted
    .map(
      (iv) => `    <interval id="${escapeXml(iv.id)}" enabled="${iv.enabled}">
      <start>${iv.start.toFixed(3)}</start>
      <end>${iv.end.toFixed(3)}</end>
      <category>${escapeXml(iv.category)}</category>
      <action>${escapeXml(iv.action)}</action>
      <label>${escapeXml(iv.label)}</label>
      <severity>${escapeXml(iv.severity)}</severity>
    </interval>`
    )
    .join('\n');

  return `<?xml version="1.0" encoding="UTF-8"?>
<safeskip version="1.0" xmlns="https://safeskip.app/schema/v1" createdAt="${escapeXml(project.createdAt || now)}" updatedAt="${escapeXml(now)}">
  <video>
    <id>${escapeXml(project.id)}</id>
    <title>${escapeXml(project.title)}</title>
    <source type="${escapeXml(project.sourceType)}">${escapeXml(project.sourceUrl)}</source>
    <duration>${project.duration.toFixed(2)}</duration>
    <thumbnail>${escapeXml(project.thumbnail || '')}</thumbnail>
    <description>${escapeXml(project.description || '')}</description>
  </video>
  <settings>
    <defaultAction>${escapeXml(project.settings.defaultAction)}</defaultAction>
    <smoothTransitionMs>${project.settings.smoothTransitionMs}</smoothTransitionMs>
    <showSkipNotification>${project.settings.showSkipNotification}</showSkipNotification>
  </settings>
  <intervals>
${intervalsXml}
  </intervals>
</safeskip>`;
}

const VALID_SOURCES: SourceType[] = ['mp4', 'hls', 'youtube', 'vimeo', 'gdrive', 'dropbox', 'local'];
const VALID_CATEGORIES: SkipCategory[] = ['ad', 'sensitive', 'violence', 'profanity', 'intro', 'outro', 'custom'];
const VALID_ACTIONS: SkipAction[] = ['skip', 'mute', 'blur'];
const VALID_SEVERITIES: Severity[] = ['low', 'medium', 'high'];

function getTagText(parent: Element | null, tag: string): string {
  if (!parent) return '';
  const el = parent.getElementsByTagName(tag)[0];
  return el?.textContent?.trim() || '';
}

export function parseSafeSkipXml(xmlText: string): VideoProject {
  const parser = new DOMParser();
  const doc = parser.parseFromString(xmlText, 'application/xml');
  const parseError = doc.getElementsByTagName('parsererror')[0];
  if (parseError) {
    throw new Error('ملف XML غير صالح: تعذّر تحليل البنية البرمجية للملف.');
  }

  const root = doc.getElementsByTagName('safeskip')[0];
  if (!root) {
    throw new Error('ملف XML لا يتبع صيغة SafeSkip القياسية (عنصر <safeskip> مفقود).');
  }

  const videoEl = root.getElementsByTagName('video')[0] ?? null;
  const sourceEl = videoEl?.getElementsByTagName('source')[0] ?? null;
  const rawType = (sourceEl?.getAttribute('type') || 'mp4') as SourceType;
  const sourceType: SourceType = VALID_SOURCES.includes(rawType) ? rawType : 'mp4';

  const settingsEl = root.getElementsByTagName('settings')[0] ?? null;
  const rawDefaultAction = (getTagText(settingsEl, 'defaultAction') || 'skip') as SkipAction;

  const intervalNodes = Array.from(root.getElementsByTagName('interval'));
  const intervals: SkipInterval[] = intervalNodes
    .map((node, index) => {
      const start = parseFloat(getTagText(node, 'start'));
      const end = parseFloat(getTagText(node, 'end'));
      if (!Number.isFinite(start) || !Number.isFinite(end) || end <= start) return null;

      const rawCat = getTagText(node, 'category') as SkipCategory;
      const rawAct = getTagText(node, 'action') as SkipAction;
      const rawSev = getTagText(node, 'severity') as Severity;

      return {
        id: node.getAttribute('id') || `int_${Date.now()}_${index}`,
        enabled: node.getAttribute('enabled') !== 'false',
        start,
        end,
        category: VALID_CATEGORIES.includes(rawCat) ? rawCat : 'custom',
        action: VALID_ACTIONS.includes(rawAct) ? rawAct : 'skip',
        label: getTagText(node, 'label') || 'فترة محددة',
        severity: VALID_SEVERITIES.includes(rawSev) ? rawSev : 'medium',
      };
    })
    .filter((item): item is SkipInterval => item !== null)
    .sort((a, b) => a.start - b.start);

  return {
    id: getTagText(videoEl, 'id') || `vid_${Date.now()}`,
    title: getTagText(videoEl, 'title') || 'فيديو مستورد من XML',
    sourceType,
    sourceUrl: sourceEl?.textContent?.trim() || '',
    duration: parseFloat(getTagText(videoEl, 'duration')) || 0,
    thumbnail: getTagText(videoEl, 'thumbnail') || '',
    description: getTagText(videoEl, 'description') || '',
    createdAt: root.getAttribute('createdAt') || new Date().toISOString(),
    updatedAt: root.getAttribute('updatedAt') || new Date().toISOString(),
    settings: {
      defaultAction: VALID_ACTIONS.includes(rawDefaultAction) ? rawDefaultAction : 'skip',
      smoothTransitionMs: parseInt(getTagText(settingsEl, 'smoothTransitionMs'), 10) || 180,
      showSkipNotification: getTagText(settingsEl, 'showSkipNotification') !== 'false',
    },
    intervals,
  };
}

export function downloadXmlFile(project: VideoProject): void {
  const xml = serializeToSafeSkipXml(project);
  const blob = new Blob([xml], { type: 'application/xml;charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const safeName = (project.title || project.id).replace(/[^a-zA-Z0-9\u0600-\u06FF_-]+/g, '_').slice(0, 50);
  const a = document.createElement('a');
  a.href = url;
  a.download = `${safeName || 'safeskip'}.xml`;
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  URL.revokeObjectURL(url);
}
