export type SourceType =
  | 'mp4'
  | 'hls'
  | 'youtube'
  | 'vimeo'
  | 'gdrive'
  | 'dropbox'
  | 'local';

export type SkipCategory =
  | 'ad'
  | 'sensitive'
  | 'violence'
  | 'profanity'
  | 'intro'
  | 'outro'
  | 'custom';

export type SkipAction = 'skip' | 'mute' | 'blur';

export type Severity = 'low' | 'medium' | 'high';

export interface SkipInterval {
  id: string;
  start: number;
  end: number;
  category: SkipCategory;
  action: SkipAction;
  label: string;
  severity: Severity;
  enabled: boolean;
}

export interface SkipSettings {
  defaultAction: SkipAction;
  smoothTransitionMs: number;
  showSkipNotification: boolean;
}

export interface VideoProject {
  id: string;
  title: string;
  sourceType: SourceType;
  sourceUrl: string;
  duration: number;
  thumbnail?: string;
  description?: string;
  createdAt?: string;
  updatedAt?: string;
  settings: SkipSettings;
  intervals: SkipInterval[];
}

export const CATEGORY_META: Record<
  SkipCategory,
  { label: string; color: string; bg: string }
> = {
  ad: { label: 'إعلان', color: '#f59e0b', bg: 'rgba(245, 158, 11, 0.22)' },
  sensitive: { label: 'مشهد حساس', color: '#ef4444', bg: 'rgba(239, 68, 68, 0.24)' },
  violence: { label: 'عنف', color: '#dc2626', bg: 'rgba(220, 38, 38, 0.24)' },
  profanity: { label: 'ألفاظ غير لائقة', color: '#f97316', bg: 'rgba(249, 115, 22, 0.24)' },
  intro: { label: 'مقدمة', color: '#14b8a6', bg: 'rgba(20, 184, 166, 0.22)' },
  outro: { label: 'خاتمة', color: '#0ea5e9', bg: 'rgba(14, 165, 233, 0.22)' },
  custom: { label: 'مخصص', color: '#a3a3a3', bg: 'rgba(163, 163, 163, 0.22)' },
};

export const ACTION_META: Record<SkipAction, { label: string }> = {
  skip: { label: 'تخطي تلقائي' },
  mute: { label: 'كتم الصوت' },
  blur: { label: 'تمويه بصري' },
};

export const SOURCE_META: Record<SourceType, { label: string }> = {
  mp4: { label: 'رابط MP4 مباشر' },
  hls: { label: 'بث HLS (.m3u8)' },
  youtube: { label: 'YouTube' },
  vimeo: { label: 'Vimeo' },
  gdrive: { label: 'Google Drive' },
  dropbox: { label: 'Dropbox' },
  local: { label: 'ملف محلي' },
};
