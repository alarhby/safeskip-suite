import React, { useEffect, useMemo, useRef, useState, useCallback } from 'react';
import Hls from 'hls.js';
import {
  Play,
  Pause,
  Volume2,
  VolumeX,
  Maximize,
  RotateCcw,
  RotateCw,
  ShieldCheck,
  ShieldOff,
  Scissors,
  EyeOff,
  Undo2,
} from 'lucide-react';
import {
  CATEGORY_META,
  type SkipInterval,
  type SourceType,
} from '../types/safeskip';
import { detectAndResolveSource } from '../utils/sourceResolver';
import { formatTimecode } from '../utils/xml';

interface VideoPlayerProps {
  sourceUrl: string;
  sourceType: SourceType;
  intervals: SkipInterval[];
  autoSkipEnabled: boolean;
  onToggleAutoSkip: () => void;
  smoothTransitionMs: number;
  showSkipNotification: boolean;
  currentTime: number;
  duration: number;
  onTimeUpdate: (time: number) => void;
  onDurationChange: (duration: number) => void;
  onMarkIn: (time: number) => void;
  onMarkOut: (time: number) => void;
  draftStart: number | null;
  draftEnd: number | null;
  seekRequest: { time: number; seq: number } | null;
}

interface SkipToast {
  interval: SkipInterval;
  fromTime: number;
  id: number;
}

declare global {
  interface Window {
    YT?: {
      Player: new (
        el: HTMLElement | string,
        opts: {
          videoId: string;
          playerVars?: Record<string, number | string>;
          events?: {
            onReady?: (e: { target: YTPlayerInstance }) => void;
            onStateChange?: (e: { data: number }) => void;
          };
        }
      ) => YTPlayerInstance;
    };
    onYouTubeIframeAPIReady?: () => void;
  }
}

interface YTPlayerInstance {
  playVideo: () => void;
  pauseVideo: () => void;
  seekTo: (seconds: number, allowSeekAhead: boolean) => void;
  getCurrentTime: () => number;
  getDuration: () => number;
  mute: () => void;
  unMute: () => void;
  isMuted: () => boolean;
  destroy: () => void;
}

export const VideoPlayer: React.FC<VideoPlayerProps> = ({
  sourceUrl,
  sourceType,
  intervals,
  autoSkipEnabled,
  onToggleAutoSkip,
  smoothTransitionMs,
  showSkipNotification,
  currentTime,
  duration,
  onTimeUpdate,
  onDurationChange,
  onMarkIn,
  onMarkOut,
  draftStart,
  draftEnd,
  seekRequest,
}) => {
  const containerRef = useRef<HTMLDivElement>(null);
  const videoRef = useRef<HTMLVideoElement>(null);
  const ytContainerRef = useRef<HTMLDivElement>(null);
  const ytPlayerRef = useRef<YTPlayerInstance | null>(null);
  const hlsRef = useRef<Hls | null>(null);

  const [isPlaying, setIsPlaying] = useState(false);
  const [isMuted, setIsMuted] = useState(false);
  const [volume, setVolume] = useState(1);
  const [playbackRate, setPlaybackRate] = useState(1);
  const [isBlurred, setIsBlurred] = useState(false);
  const [activeOverlayInterval, setActiveOverlayInterval] = useState<SkipInterval | null>(null);
  const [isSkippingFade, setIsSkippingFade] = useState(false);
  const [toast, setToast] = useState<SkipToast | null>(null);
  const [hoverTime, setHoverTime] = useState<number | null>(null);
  const [hoverPct, setHoverPct] = useState(0);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  const bypassedIdsRef = useRef<Set<string>>(new Set());
  const autoMutedByIntervalRef = useRef<boolean>(false);
  const userMutedBeforeIntervalRef = useRef<boolean>(false);
  const lastSkipAtRef = useRef<number>(0);

  const resolved = useMemo(
    () => detectAndResolveSource(sourceUrl, sourceType),
    [sourceUrl, sourceType]
  );

  const isHtml5 =
    resolved.sourceType === 'mp4' ||
    resolved.sourceType === 'hls' ||
    resolved.sourceType === 'local' ||
    resolved.sourceType === 'gdrive' ||
    resolved.sourceType === 'dropbox';

  const seekTo = useCallback(
    (seconds: number) => {
      const clamped = Math.max(0, duration > 0 ? Math.min(seconds, duration) : seconds);
      if (isHtml5 && videoRef.current) {
        videoRef.current.currentTime = clamped;
      } else if (resolved.sourceType === 'youtube' && ytPlayerRef.current) {
        ytPlayerRef.current.seekTo(clamped, true);
      }
      onTimeUpdate(clamped);
    },
    [duration, isHtml5, onTimeUpdate, resolved.sourceType]
  );

  // External seek requests (e.g., clicking an interval in the editor)
  useEffect(() => {
    if (!seekRequest) return;
    bypassedIdsRef.current.clear();
    seekTo(seekRequest.time);
  }, [seekRequest, seekTo]);

  // Setup HTML5 / HLS video source
  useEffect(() => {
    setErrorMsg(null);
    setIsPlaying(false);
    setIsBlurred(false);
    setActiveOverlayInterval(null);
    bypassedIdsRef.current.clear();

    if (hlsRef.current) {
      hlsRef.current.destroy();
      hlsRef.current = null;
    }

    if (!isHtml5 || !videoRef.current || !resolved.playableUrl) return;
    const video = videoRef.current;

    if (resolved.sourceType === 'hls') {
      if (Hls.isSupported()) {
        const hls = new Hls({ enableWorker: true });
        hls.loadSource(resolved.playableUrl);
        hls.attachMedia(video);
        hls.on(Hls.Events.ERROR, (_ev, data) => {
          if (data.fatal) {
            setErrorMsg('تعذّر تحميل بث HLS. تأكد من صلاحية الرابط ودعم CORS.');
          }
        });
        hlsRef.current = hls;
      } else if (video.canPlayType('application/vnd.apple.mpegurl')) {
        video.src = resolved.playableUrl;
      } else {
        setErrorMsg('المتصفح الحالي لا يدعم تشغيل بث HLS.');
      }
    } else {
      video.src = resolved.playableUrl;
      video.load();
    }

    return () => {
      if (hlsRef.current) {
        hlsRef.current.destroy();
        hlsRef.current = null;
      }
    };
  }, [isHtml5, resolved.playableUrl, resolved.sourceType]);

  // Setup YouTube IFrame API when source is YouTube
  useEffect(() => {
    if (resolved.sourceType !== 'youtube' || !resolved.embedId) {
      if (ytPlayerRef.current) {
        ytPlayerRef.current.destroy();
        ytPlayerRef.current = null;
      }
      return;
    }

    let cancelled = false;
    const initPlayer = () => {
      if (cancelled || !ytContainerRef.current || !window.YT?.Player) return;
      if (ytPlayerRef.current) {
        ytPlayerRef.current.destroy();
      }
      ytContainerRef.current.innerHTML = '';
      const mount = document.createElement('div');
      ytContainerRef.current.appendChild(mount);

      ytPlayerRef.current = new window.YT.Player(mount, {
        videoId: resolved.embedId!,
        playerVars: { rel: 0, modestbranding: 1, playsinline: 1 },
        events: {
          onReady: (e) => {
            const dur = e.target.getDuration();
            if (dur > 0) onDurationChange(dur);
          },
          onStateChange: (e) => {
            setIsPlaying(e.data === 1);
          },
        },
      });
    };

    if (window.YT?.Player) {
      initPlayer();
    } else {
      const existingScript = document.querySelector('script[src="https://www.youtube.com/iframe_api"]');
      if (!existingScript) {
        const script = document.createElement('script');
        script.src = 'https://www.youtube.com/iframe_api';
        document.body.appendChild(script);
      }
      const prev = window.onYouTubeIframeAPIReady;
      window.onYouTubeIframeAPIReady = () => {
        prev?.();
        initPlayer();
      };
    }

    return () => {
      cancelled = true;
      if (ytPlayerRef.current) {
        ytPlayerRef.current.destroy();
        ytPlayerRef.current = null;
      }
    };
  }, [resolved.sourceType, resolved.embedId, onDurationChange]);

  // Core Auto-Skip / Mute / Blur Engine
  const evaluateIntervals = useCallback(
    (nowTime: number) => {
      if (!autoSkipEnabled) {
        setIsBlurred(false);
        setActiveOverlayInterval(null);
        if (autoMutedByIntervalRef.current) {
          autoMutedByIntervalRef.current = false;
          if (isHtml5 && videoRef.current) {
            videoRef.current.muted = userMutedBeforeIntervalRef.current;
          } else if (resolved.sourceType === 'youtube' && ytPlayerRef.current) {
            if (!userMutedBeforeIntervalRef.current) ytPlayerRef.current.unMute();
          }
          setIsMuted(userMutedBeforeIntervalRef.current);
        }
        return;
      }

      const active = intervals.find(
        (iv) =>
          iv.enabled &&
          !bypassedIdsRef.current.has(iv.id) &&
          nowTime >= iv.start &&
          nowTime < iv.end - 0.08
      );

      if (!active) {
        setIsBlurred(false);
        setActiveOverlayInterval(null);
        if (autoMutedByIntervalRef.current) {
          autoMutedByIntervalRef.current = false;
          if (isHtml5 && videoRef.current) {
            videoRef.current.muted = userMutedBeforeIntervalRef.current;
          } else if (resolved.sourceType === 'youtube' && ytPlayerRef.current) {
            if (!userMutedBeforeIntervalRef.current) ytPlayerRef.current.unMute();
          }
          setIsMuted(userMutedBeforeIntervalRef.current);
        }
        return;
      }

      if (active.action === 'skip') {
        const nowMs = Date.now();
        if (nowMs - lastSkipAtRef.current < 350) return;
        lastSkipAtRef.current = nowMs;

        if (smoothTransitionMs > 0) {
          setIsSkippingFade(true);
          window.setTimeout(() => setIsSkippingFade(false), smoothTransitionMs);
        }

        seekTo(active.end + 0.05);
        if (showSkipNotification) {
          const toastId = Date.now();
          setToast({ interval: active, fromTime: active.start, id: toastId });
          window.setTimeout(() => {
            setToast((curr) => (curr?.id === toastId ? null : curr));
          }, 4200);
        }
      } else if (active.action === 'blur') {
        setIsBlurred(true);
        setActiveOverlayInterval(active);
      } else if (active.action === 'mute') {
        setIsBlurred(false);
        setActiveOverlayInterval(active);
        if (!autoMutedByIntervalRef.current) {
          userMutedBeforeIntervalRef.current = isMuted;
          autoMutedByIntervalRef.current = true;
          if (isHtml5 && videoRef.current) {
            videoRef.current.muted = true;
          } else if (resolved.sourceType === 'youtube' && ytPlayerRef.current) {
            ytPlayerRef.current.mute();
          }
          setIsMuted(true);
        }
      }
    },
    [
      autoSkipEnabled,
      intervals,
      isHtml5,
      isMuted,
      resolved.sourceType,
      seekTo,
      showSkipNotification,
      smoothTransitionMs,
    ]
  );

  // High-frequency monitor for smooth frame-accurate skipping
  useEffect(() => {
    const timer = window.setInterval(() => {
      if (isHtml5 && videoRef.current && !videoRef.current.paused) {
        const t = videoRef.current.currentTime;
        onTimeUpdate(t);
        evaluateIntervals(t);
      } else if (resolved.sourceType === 'youtube' && ytPlayerRef.current && isPlaying) {
        const t = ytPlayerRef.current.getCurrentTime?.() ?? 0;
        const d = ytPlayerRef.current.getDuration?.() ?? 0;
        if (d > 0 && d !== duration) onDurationChange(d);
        onTimeUpdate(t);
        evaluateIntervals(t);
      }
    }, 80);
    return () => window.clearInterval(timer);
  }, [duration, evaluateIntervals, isHtml5, isPlaying, onDurationChange, onTimeUpdate, resolved.sourceType]);

  const togglePlay = useCallback(() => {
    if (isHtml5 && videoRef.current) {
      if (videoRef.current.paused) {
        videoRef.current.play().catch(() => {});
      } else {
        videoRef.current.pause();
      }
    } else if (resolved.sourceType === 'youtube' && ytPlayerRef.current) {
      if (isPlaying) ytPlayerRef.current.pauseVideo();
      else ytPlayerRef.current.playVideo();
    }
  }, [isHtml5, isPlaying, resolved.sourceType]);

  // Keyboard shortcuts (Space, Left/Right, I, O)
  useEffect(() => {
    const handleKey = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement | null)?.tagName;
      if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return;

      if (e.code === 'Space') {
        e.preventDefault();
        togglePlay();
      } else if (e.code === 'ArrowRight') {
        e.preventDefault();
        seekTo(currentTime + 5);
      } else if (e.code === 'ArrowLeft') {
        e.preventDefault();
        seekTo(currentTime - 5);
      } else if (e.key.toLowerCase() === 'i') {
        e.preventDefault();
        onMarkIn(currentTime);
      } else if (e.key.toLowerCase() === 'o') {
        e.preventDefault();
        onMarkOut(currentTime);
      }
    };
    window.addEventListener('keydown', handleKey);
    return () => window.removeEventListener('keydown', handleKey);
  }, [currentTime, onMarkIn, onMarkOut, seekTo, togglePlay]);

  const handleToggleMute = () => {
    const next = !isMuted;
    autoMutedByIntervalRef.current = false;
    setIsMuted(next);
    if (isHtml5 && videoRef.current) videoRef.current.muted = next;
    else if (resolved.sourceType === 'youtube' && ytPlayerRef.current) {
      if (next) ytPlayerRef.current.mute();
      else ytPlayerRef.current.unMute();
    }
  };

  const handleVolumeChange = (val: number) => {
    setVolume(val);
    setIsMuted(val === 0);
    if (videoRef.current) {
      videoRef.current.volume = val;
      videoRef.current.muted = val === 0;
    }
  };

  const handleRateCycle = () => {
    const rates = [1, 1.25, 1.5, 2, 0.75];
    const next = rates[(rates.indexOf(playbackRate) + 1) % rates.length];
    setPlaybackRate(next);
    if (videoRef.current) videoRef.current.playbackRate = next;
  };

  const handleFullscreen = () => {
    if (!containerRef.current) return;
    if (document.fullscreenElement) document.exitFullscreen();
    else containerRef.current.requestFullscreen().catch(() => {});
  };

  const handleUndoSkip = () => {
    if (!toast) return;
    bypassedIdsRef.current.add(toast.interval.id);
    seekTo(toast.fromTime);
    setToast(null);
  };

  const handleScrub = (e: React.MouseEvent<HTMLDivElement>) => {
    if (duration <= 0) return;
    const rect = e.currentTarget.getBoundingClientRect();
    // Timeline flows left-to-right for standard video timecodes even in RTL UI
    const pct = Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width));
    seekTo(pct * duration);
  };

  const handleScrubHover = (e: React.MouseEvent<HTMLDivElement>) => {
    if (duration <= 0) return;
    const rect = e.currentTarget.getBoundingClientRect();
    const pct = Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width));
    setHoverPct(pct * 100);
    setHoverTime(pct * duration);
  };

  const progressPct = duration > 0 ? Math.min(100, (currentTime / duration) * 100) : 0;

  return (
    <div className="player-shell" ref={containerRef} id="safeskip-player-shell">
      <div className="player-viewport">
        {isHtml5 ? (
          <video
            ref={videoRef}
            className={`player-video ${isBlurred ? 'is-blurred' : ''}`}
            playsInline
            onClick={togglePlay}
            onPlay={() => setIsPlaying(true)}
            onPause={() => setIsPlaying(false)}
            onLoadedMetadata={(e) => {
              const d = e.currentTarget.duration;
              if (Number.isFinite(d) && d > 0) onDurationChange(d);
            }}
            onError={() => {
              if (resolved.playableUrl) {
                setErrorMsg('تعذّر تشغيل مصدر الفيديو. تحقق من الرابط أو جرّب ملفاً محلياً.');
              }
            }}
          />
        ) : resolved.sourceType === 'youtube' ? (
          <div
            ref={ytContainerRef}
            className={`player-iframe-wrap ${isBlurred ? 'is-blurred' : ''}`}
          />
        ) : (
          <iframe
            src={resolved.playableUrl}
            title="مشغل الفيديو"
            className={`player-iframe-wrap ${isBlurred ? 'is-blurred' : ''}`}
            allow="autoplay; fullscreen; picture-in-picture"
            allowFullScreen
          />
        )}

        {/* Smooth transition curtain during auto-skip */}
        <div className={`player-skip-curtain ${isSkippingFade ? 'active' : ''}`} />

        {/* Active Blur / Mute overlay badge */}
        {activeOverlayInterval && (
          <div className="player-active-guard" role="status">
            <EyeOff size={16} />
            <span>
              {activeOverlayInterval.action === 'blur' ? 'تمويه تلقائي: ' : 'كتم صوت تلقائي: '}
              {activeOverlayInterval.label || CATEGORY_META[activeOverlayInterval.category].label}
            </span>
          </div>
        )}

        {/* Auto-Skip Toast with Undo */}
        {toast && (
          <div className="player-skip-toast" role="status">
            <div className="player-skip-toast-info">
              <ShieldCheck size={17} className="accent-teal" />
              <div>
                <strong>تم التخطي تلقائياً</strong>
                <span>
                  {toast.interval.label || CATEGORY_META[toast.interval.category].label} (
                  {formatTimecode(toast.interval.start)} → {formatTimecode(toast.interval.end)})
                </span>
              </div>
            </div>
            <button type="button" className="btn-undo-skip" onClick={handleUndoSkip}>
              <Undo2 size={14} />
              <span>مشاهدة المقطع</span>
            </button>
          </div>
        )}

        {errorMsg && (
          <div className="player-error-banner">
            <span>{errorMsg}</span>
          </div>
        )}
      </div>

      {/* Custom Interactive Timeline (LTR for intuitive timecode progression) */}
      <div className="player-controls">
        <div
          className="timeline-track-wrap"
          dir="ltr"
          onClick={handleScrub}
          onMouseMove={handleScrubHover}
          onMouseLeave={() => setHoverTime(null)}
          id="video-timeline-scrubber"
        >
          {hoverTime !== null && (
            <div className="timeline-tooltip" style={{ left: `${hoverPct}%` }}>
              {formatTimecode(hoverTime, true)}
            </div>
          )}

          <div className="timeline-track">
            {/* Render all skip intervals directly on the timeline */}
            {duration > 0 &&
              intervals.map((iv) => {
                const left = (iv.start / duration) * 100;
                const width = Math.max(0.6, ((iv.end - iv.start) / duration) * 100);
                const meta = CATEGORY_META[iv.category];
                return (
                  <div
                    key={iv.id}
                    className={`timeline-interval-segment ${iv.enabled ? '' : 'disabled'}`}
                    style={{
                      left: `${left}%`,
                      width: `${width}%`,
                      backgroundColor: meta.color,
                    }}
                    title={`${iv.label || meta.label} (${formatTimecode(iv.start)} - ${formatTimecode(iv.end)})`}
                  />
                );
              })}

            {/* Draft In/Out selection range */}
            {duration > 0 && draftStart !== null && (
              <div
                className="timeline-draft-marker"
                style={{
                  left: `${(draftStart / duration) * 100}%`,
                  width:
                    draftEnd !== null && draftEnd > draftStart
                      ? `${((draftEnd - draftStart) / duration) * 100}%`
                      : '3px',
                }}
              />
            )}

            <div className="timeline-progress" style={{ width: `${progressPct}%` }} />
            <div className="timeline-playhead" style={{ left: `${progressPct}%` }} />
          </div>
        </div>

        <div className="controls-row">
          <div className="controls-group">
            <button
              type="button"
              id="btn-play-pause"
              className="ctrl-btn primary"
              onClick={togglePlay}
              title="تشغيل / إيقاف (Space)"
            >
              {isPlaying ? <Pause size={18} /> : <Play size={18} />}
            </button>

            <button
              type="button"
              className="ctrl-btn"
              onClick={() => seekTo(currentTime - 5)}
              title="رجوع 5 ثوانٍ"
            >
              <RotateCcw size={16} />
            </button>

            <button
              type="button"
              className="ctrl-btn"
              onClick={() => seekTo(currentTime + 5)}
              title="تقديم 5 ثوانٍ"
            >
              <RotateCw size={16} />
            </button>

            <div className="timecode-readout" dir="ltr">
              <span>{formatTimecode(currentTime, true)}</span>
              <span className="timecode-sep">/</span>
              <span className="timecode-total">{formatTimecode(duration)}</span>
            </div>
          </div>

          <div className="controls-group mark-group">
            <button
              type="button"
              id="btn-mark-in"
              className="btn-mark"
              onClick={() => onMarkIn(currentTime)}
              title="تحديد بداية فترة التخطي (اختصار: I)"
            >
              <Scissors size={14} />
              <span>بداية [I]</span>
            </button>
            <button
              type="button"
              id="btn-mark-out"
              className="btn-mark"
              onClick={() => onMarkOut(currentTime)}
              title="تحديد نهاية فترة التخطي (اختصار: O)"
            >
              <Scissors size={14} />
              <span>نهاية [O]</span>
            </button>
          </div>

          <div className="controls-group">
            <button
              type="button"
              id="btn-toggle-autoskip"
              className={`btn-autoskip-toggle ${autoSkipEnabled ? 'on' : 'off'}`}
              onClick={onToggleAutoSkip}
            >
              {autoSkipEnabled ? <ShieldCheck size={15} /> : <ShieldOff size={15} />}
              <span>{autoSkipEnabled ? 'التخطي مفعّل' : 'التخطي متوقف'}</span>
            </button>

            <button type="button" className="ctrl-btn text-mono" onClick={handleRateCycle} title="سرعة التشغيل">
              {playbackRate}x
            </button>

            <button type="button" className="ctrl-btn" onClick={handleToggleMute} title="كتم الصوت">
              {isMuted ? <VolumeX size={17} /> : <Volume2 size={17} />}
            </button>

            <input
              type="range"
              min={0}
              max={1}
              step={0.05}
              value={isMuted ? 0 : volume}
              onChange={(e) => handleVolumeChange(parseFloat(e.target.value))}
              className="volume-slider"
              aria-label="مستوى الصوت"
            />

            <button type="button" className="ctrl-btn" onClick={handleFullscreen} title="ملء الشاشة">
              <Maximize size={16} />
            </button>
          </div>
        </div>
      </div>
    </div>
  );
};
