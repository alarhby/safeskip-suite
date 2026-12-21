import { useCallback, useEffect, useState } from 'react';
import {
  Clapperboard,
  Library,
  Plus,
  Save,
  Download,
  CheckCircle2,
  Smartphone,
} from 'lucide-react';
import { SOURCE_META, type SkipInterval, type VideoProject } from './types/safeskip';
import { VideoPlayer } from './components/VideoPlayer';
import { IntervalEditor } from './components/IntervalEditor';
import { LibraryView } from './components/LibraryView';
import { SourceModal } from './components/SourceModal';
import { downloadXmlFile, parseSafeSkipXml } from './utils/xml';

const FALLBACK_PROJECT: VideoProject = {
  id: 'vid_bbb_001',
  title: 'Big Buck Bunny — عرض تجريبي للتخطي التلقائي',
  sourceType: 'mp4',
  sourceUrl: 'https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4',
  duration: 596.47,
  thumbnail: 'https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/images/BigBuckBunny.jpg',
  description: 'فيلم تجريبي لاختبار التخطي التلقائي والتمويه وكتم الصوت.',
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
  ],
};

export function App() {
  const [view, setView] = useState<'studio' | 'library'>('studio');
  const [library, setLibrary] = useState<VideoProject[]>([FALLBACK_PROJECT]);
  const [project, setProject] = useState<VideoProject>(FALLBACK_PROJECT);
  const [autoSkipEnabled, setAutoSkipEnabled] = useState(true);
  const [currentTime, setCurrentTime] = useState(0);
  const [draftStart, setDraftStart] = useState<number | null>(null);
  const [draftEnd, setDraftEnd] = useState<number | null>(null);
  const [seekRequest, setSeekRequest] = useState<{ time: number; seq: number } | null>(null);
  const [sourceModalOpen, setSourceModalOpen] = useState(false);
  const [statusBanner, setStatusBanner] = useState<string | null>(null);

  const showStatus = useCallback((msg: string) => {
    setStatusBanner(msg);
    window.setTimeout(() => {
      setStatusBanner((prev) => (prev === msg ? null : prev));
    }, 3000);
  }, []);

  // Load library from Express API on startup
  useEffect(() => {
    fetch('/api/library')
      .then((res) => (res.ok ? res.json() : null))
      .then((data) => {
        if (data?.items && Array.isArray(data.items) && data.items.length > 0) {
          setLibrary(data.items);
          setProject(data.items[0]);
        }
      })
      .catch(() => {
        // Offline fallback already populated
      });
  }, []);

  const persistProject = useCallback(
    async (proj: VideoProject) => {
      setLibrary((prev) => {
        const idx = prev.findIndex((p) => p.id === proj.id);
        if (idx >= 0) {
          const copy = [...prev];
          copy[idx] = proj;
          return copy;
        }
        return [proj, ...prev];
      });

      if (proj.sourceType === 'local') {
        showStatus('تم تحديث المشروع محلياً (يمكنك تصدير ملف XML مباشرة).');
        return;
      }

      try {
        const res = await fetch('/api/library', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(proj),
        });
        if (res.ok) {
          showStatus('تم الحفظ في المكتبة وتحديث ملف XML على الخادم.');
        }
      } catch {
        showStatus('تم الحفظ محلياً (خادم المكتبة غير متصل حالياً).');
      }
    },
    [showStatus]
  );

  const handleAddInterval = (interval: SkipInterval) => {
    setProject((prev) => ({
      ...prev,
      intervals: [...prev.intervals, interval].sort((a, b) => a.start - b.start),
    }));
    showStatus('تمت إضافة فترة التخطي إلى الشريط الزمني.');
  };

  const handleToggleInterval = (id: string) => {
    setProject((prev) => ({
      ...prev,
      intervals: prev.intervals.map((iv) =>
        iv.id === id ? { ...iv, enabled: !iv.enabled } : iv
      ),
    }));
  };

  const handleDeleteInterval = (id: string) => {
    setProject((prev) => ({
      ...prev,
      intervals: prev.intervals.filter((iv) => iv.id !== id),
    }));
  };

  const handleSeekTo = (seconds: number) => {
    setSeekRequest((prev) => ({ time: seconds, seq: (prev?.seq ?? 0) + 1 }));
  };

  const handleImportXmlText = (xmlText: string) => {
    try {
      const parsed = parseSafeSkipXml(xmlText);
      // If XML has no source URL, apply its intervals onto current video
      if (!parsed.sourceUrl) {
        setProject((prev) => ({
          ...prev,
          settings: parsed.settings,
          intervals: parsed.intervals,
        }));
      } else {
        setProject(parsed);
      }
      showStatus(`تم استيراد ${parsed.intervals.length} فترة تخطي من ملف XML بنجاح.`);
    } catch (err) {
      showStatus(err instanceof Error ? err.message : 'تعذّر قراءة ملف XML');
    }
  };

  const handleLoadProject = (nextProj: VideoProject, saveToLib = false) => {
    setProject(nextProj);
    setCurrentTime(0);
    setDraftStart(null);
    setDraftEnd(null);
    setView('studio');
    if (saveToLib) {
      persistProject(nextProj);
    }
  };

  const handleDeleteFromLibrary = async (id: string) => {
    setLibrary((prev) => prev.filter((item) => item.id !== id));
    try {
      await fetch(`/api/library/${encodeURIComponent(id)}`, { method: 'DELETE' });
      showStatus('تم حذف الفيديو وملف الـ XML الخاص به من المكتبة.');
    } catch {
      // ignore offline
    }
  };

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand-area">
          <div className="brand-mark">
            <Clapperboard size={20} />
          </div>
          <div>
            <h1 className="brand-title">SafeSkip Studio</h1>
            <p className="brand-subtitle">مشغل الفيديو الذكي ومحرر التخطي التلقائي عبر XML</p>
          </div>
        </div>

        <nav className="main-nav" aria-label="التنقل الرئيسي">
          <button
            type="button"
            id="nav-studio"
            className={`nav-btn ${view === 'studio' ? 'active' : ''}`}
            onClick={() => setView('studio')}
          >
            <Clapperboard size={16} />
            <span>المشغّل والمحرّر</span>
          </button>
          <button
            type="button"
            id="nav-library"
            className={`nav-btn ${view === 'library' ? 'active' : ''}`}
            onClick={() => setView('library')}
          >
            <Library size={16} />
            <span>مكتبة الفيديو ({library.length})</span>
          </button>
        </nav>

        <div className="topbar-actions">
          <button
            type="button"
            id="btn-open-source-modal"
            className="btn-secondary"
            onClick={() => setSourceModalOpen(true)}
          >
            <Plus size={16} />
            <span>مصدر جديد</span>
          </button>
          <button
            type="button"
            id="btn-save-library"
            className="btn-secondary"
            onClick={() => persistProject(project)}
          >
            <Save size={15} />
            <span>حفظ للمكتبة</span>
          </button>
          <button
            type="button"
            id="btn-quick-export-xml"
            className="btn-primary"
            onClick={() => downloadXmlFile(project)}
          >
            <Download size={15} />
            <span>تصدير XML</span>
          </button>
        </div>
      </header>

      {statusBanner && (
        <div className="status-toast" role="status">
          <CheckCircle2 size={16} />
          <span>{statusBanner}</span>
        </div>
      )}

      <main className="main-content">
        {view === 'studio' ? (
          <div className="studio-layout">
            <section className="player-column">
              <div className="video-header-bar">
                <div>
                  <div className="video-title-row">
                    <h2>{project.title}</h2>
                    <span className="source-pill">{SOURCE_META[project.sourceType].label}</span>
                  </div>
                  {project.description && (
                    <p className="video-desc">{project.description}</p>
                  )}
                </div>
                <div className="mobile-sync-hint" title="متوافق مع تطبيق Android Native عبر API">
                  <Smartphone size={15} />
                  <span>متوافق مع تطبيق الموبايل</span>
                </div>
              </div>

              <VideoPlayer
                sourceUrl={project.sourceUrl}
                sourceType={project.sourceType}
                intervals={project.intervals}
                autoSkipEnabled={autoSkipEnabled}
                onToggleAutoSkip={() => setAutoSkipEnabled((v) => !v)}
                smoothTransitionMs={project.settings.smoothTransitionMs}
                showSkipNotification={project.settings.showSkipNotification}
                currentTime={currentTime}
                duration={project.duration}
                onTimeUpdate={setCurrentTime}
                onDurationChange={(d) =>
                  setProject((prev) => (prev.duration === d ? prev : { ...prev, duration: d }))
                }
                onMarkIn={(t) => setDraftStart(t)}
                onMarkOut={(t) => setDraftEnd(t)}
                draftStart={draftStart}
                draftEnd={draftEnd}
                seekRequest={seekRequest}
              />

              <div className="shortcuts-bar">
                <span>اختصارات التحرير السريع:</span>
                <kbd>Space</kbd> تشغيل/إيقاف
                <kbd>I</kbd> تحديد البداية
                <kbd>O</kbd> تحديد النهاية
                <kbd>←</kbd> <kbd>→</kbd> تقديم/رجوع 5 ثوانٍ
              </div>
            </section>

            <IntervalEditor
              project={project}
              currentTime={currentTime}
              draftStart={draftStart}
              draftEnd={draftEnd}
              onDraftStartChange={setDraftStart}
              onDraftEndChange={setDraftEnd}
              onAddInterval={handleAddInterval}
              onToggleInterval={handleToggleInterval}
              onDeleteInterval={handleDeleteInterval}
              onSeekTo={handleSeekTo}
              onImportXmlText={handleImportXmlText}
            />
          </div>
        ) : (
          <LibraryView
            items={library}
            activeId={project.id}
            onSelectVideo={(item) => handleLoadProject(item, false)}
            onDeleteVideo={handleDeleteFromLibrary}
            onOpenNewSource={() => setSourceModalOpen(true)}
          />
        )}
      </main>

      <SourceModal
        isOpen={sourceModalOpen}
        onClose={() => setSourceModalOpen(false)}
        onLoadProject={handleLoadProject}
      />
    </div>
  );
}

export default App;
