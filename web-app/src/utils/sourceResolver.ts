import type { SourceType } from '../types/safeskip';

export interface ResolvedSource {
  sourceType: SourceType;
  playableUrl: string;
  embedId?: string;
  originalUrl: string;
}

export function extractYouTubeId(url: string): string | null {
  const patterns = [
    /(?:youtube\.com\/watch\?v=|youtu\.be\/|youtube\.com\/embed\/|youtube\.com\/shorts\/)([a-zA-Z0-9_-]{11})/,
  ];
  for (const regex of patterns) {
    const match = url.match(regex);
    if (match) return match[1];
  }
  return null;
}

export function extractVimeoId(url: string): string | null {
  const match = url.match(/vimeo\.com\/(?:video\/)?(\d+)/);
  return match ? match[1] : null;
}

export function extractGoogleDriveId(url: string): string | null {
  const patterns = [
    /drive\.google\.com\/file\/d\/([a-zA-Z0-9_-]+)/,
    /drive\.google\.com\/open\?id=([a-zA-Z0-9_-]+)/,
    /drive\.google\.com\/uc\?.*id=([a-zA-Z0-9_-]+)/,
  ];
  for (const regex of patterns) {
    const match = url.match(regex);
    if (match) return match[1];
  }
  return null;
}

export function detectAndResolveSource(rawUrl: string, forcedType?: SourceType): ResolvedSource {
  const url = rawUrl.trim();

  if (forcedType === 'local' || url.startsWith('blob:')) {
    return { sourceType: 'local', playableUrl: url, originalUrl: url };
  }

  const ytId = extractYouTubeId(url);
  if (ytId) {
    return {
      sourceType: 'youtube',
      playableUrl: `https://www.youtube.com/embed/${ytId}?enablejsapi=1&rel=0&modestbranding=1`,
      embedId: ytId,
      originalUrl: url,
    };
  }

  const vimeoId = extractVimeoId(url);
  if (vimeoId) {
    return {
      sourceType: 'vimeo',
      playableUrl: `https://player.vimeo.com/video/${vimeoId}?api=1`,
      embedId: vimeoId,
      originalUrl: url,
    };
  }

  const gdriveId = extractGoogleDriveId(url);
  if (gdriveId) {
    return {
      sourceType: 'gdrive',
      playableUrl: `https://drive.google.com/uc?export=download&id=${gdriveId}`,
      embedId: gdriveId,
      originalUrl: url,
    };
  }

  if (url.includes('dropbox.com')) {
    const direct = url.replace(/[?&]dl=0/, '').includes('?')
      ? `${url.replace(/[?&]dl=0/, '')}&raw=1`
      : `${url.replace(/[?&]dl=0/, '')}?raw=1`;
    return {
      sourceType: 'dropbox',
      playableUrl: direct,
      originalUrl: url,
    };
  }

  if (forcedType === 'hls' || /\.m3u8(\?|$)/i.test(url)) {
    return {
      sourceType: 'hls',
      playableUrl: url,
      originalUrl: url,
    };
  }

  return {
    sourceType: forcedType || 'mp4',
    playableUrl: url,
    originalUrl: url,
  };
}
