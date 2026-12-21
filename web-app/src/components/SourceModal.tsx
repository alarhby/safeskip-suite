import React, { useState } from 'react';
import { X, Link2, HardDrive, FileCode2, UploadCloud } from 'lucide-react';
import { SOURCE_META, type VideoProject } from '../types/safeskip';
import { detectAndResolveSource } from '../utils/sourceResolver';
import { parseSafeSkipXml } from '../utils/xml';

interface SourceModalProps {
  isOpen: boolean;
  onClose: () => void;
  onLoadProject: (project: VideoProject, saveToLibrary?: boolean) => void;
}

export const SourceModal: React.FC<SourceModalProps> = ({
  isOpen,
  onClose,
  onLoadProject,
}) => {
  const [tab, setTab] = useState<'url' | 'local' | 'xml'>('url');
  const [title, setTitle] = useState('');
  const [url, setUrl] = useState('');
  const [description, setDescription] = useState('');
  const [saveToLib, setSaveToLib] = useState(true);
  const [uploading, setUploading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (!isOpen) return null;

  const detected = url.trim() ? detectAndResolveSource(url) : null;

  const handleUrlSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    if (!url.trim()) {
      setError('يرجى إدخال رابط الفيديو أو البث.');
      return;
    }
    const resolved = detectAndResolveSource(url);
    const project: VideoProject = {
      id: `vid_${Date.now()}`,
      title: title.trim() || `فيديو (${SOURCE_META[resolved.sourceType].label})`,
      sourceType: resolved.sourceType,
      sourceUrl: resolved.originalUrl,
      duration: 0,
      description: description.trim(),
      settings: {
        defaultAction: 'skip',
        smoothTransitionMs: 180,
        showSkipNotification: true,
      },
      intervals: [],
    };
    onLoadProject(project, saveToLib);
    setTitle('');
    setUrl('');
    setDescription('');
    onClose();
  };

  const handleLocalFile = async (
    e: React.ChangeEvent<HTMLInputElement>,
    uploadToServer: boolean
  ) => {
    const file = e.target.files?.[0];
    if (!file) return;
    setError(null);

    if (uploadToServer) {
      try {
        setUploading(true);
        const form = new FormData();
        form.append('video', file);
        const res = await fetch('/api/upload', { method: 'POST', body: form });
        if (!res.ok) throw new Error('فشل رفع الملف إلى المكتبة');
        const data = await res.json();
        const project: VideoProject = {
          id: `vid_${Date.now()}`,
          title: title.trim() || file.name.replace(/\.[^.]+$/, ''),
          sourceType: 'mp4',
          sourceUrl: data.streamUrl,
          duration: 0,
          description: `ملف مرفوع إلى مكتبة البث (${(file.size / (1024 * 1024)).toFixed(1)} MB)`,
          settings: {
            defaultAction: 'skip',
            smoothTransitionMs: 180,
            showSkipNotification: true,
          },
          intervals: [],
        };
        onLoadProject(project, true);
        onClose();
      } catch (err) {
        setError(err instanceof Error ? err.message : 'تعذّر رفع الفيديو');
      } finally {
        setUploading(false);
      }
    } else {
      const blobUrl = URL.createObjectURL(file);
      const project: VideoProject = {
        id: `vid_local_${Date.now()}`,
        title: title.trim() || file.name.replace(/\.[^.]+$/, ''),
        sourceType: 'local',
        sourceUrl: blobUrl,
        duration: 0,
        description: `تشغيل محلي مباشر (${file.name})`,
        settings: {
          defaultAction: 'skip',
          smoothTransitionMs: 180,
          showSkipNotification: true,
        },
        intervals: [],
      };
      onLoadProject(project, false);
      onClose();
    }
    e.target.value = '';
  };

  const handleXmlImport = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    setError(null);
    const reader = new FileReader();
    reader.onload = () => {
      try {
        const parsed = parseSafeSkipXml(String(reader.result || ''));
        onLoadProject(parsed, saveToLib);
        onClose();
      } catch (err) {
        setError(err instanceof Error ? err.message : 'ملف XML غير صالح');
      }
    };
    reader.readAsText(file);
    e.target.value = '';
  };

  return (
    <div className="modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="source-modal-title">
      <div className="modal-sheet">
        <div className="modal-header">
          <h2 id="source-modal-title">إضافة مصدر فيديو جديد</h2>
          <button type="button" className="icon-btn" onClick={onClose} aria-label="إغلاق">
            <X size={18} />
          </button>
        </div>

        <div className="modal-tabs">
          <button
            type="button"
            className={`modal-tab ${tab === 'url' ? 'active' : ''}`}
            onClick={() => setTab('url')}
          >
            <Link2 size={15} />
            <span>رابط بث / سحابي</span>
          </button>
          <button
            type="button"
            className={`modal-tab ${tab === 'local' ? 'active' : ''}`}
            onClick={() => setTab('local')}
          >
            <HardDrive size={15} />
            <span>ملف محلي</span>
          </button>
          <button
            type="button"
            className={`modal-tab ${tab === 'xml' ? 'active' : ''}`}
            onClick={() => setTab('xml')}
          >
            <FileCode2 size={15} />
            <span>فتح ملف XML</span>
          </button>
        </div>

        <div className="modal-body">
          {tab === 'url' && (
            <form onSubmit={handleUrlSubmit} className="stack-form">
              <div className="field">
                <label htmlFor="modal-video-url">رابط الفيديو (MP4، HLS .m3u8، YouTube، Vimeo، Google Drive، Dropbox)</label>
                <input
                  id="modal-video-url"
                  type="url"
                  dir="ltr"
                  placeholder="https://example.com/video.mp4 أو رابط YouTube / Google Drive"
                  value={url}
                  onChange={(e) => setUrl(e.target.value)}
                  required
                />
                {detected && (
                  <span className="detected-badge">
                    المصدر المكتشف تلقائياً: <strong>{SOURCE_META[detected.sourceType].label}</strong>
                  </span>
                )}
              </div>

              <div className="field">
                <label htmlFor="modal-video-title">عنوان الفيديو</label>
                <input
                  id="modal-video-title"
                  type="text"
                  placeholder="مثال: الحلقة الأولى — وثائقي الطبيعة"
                  value={title}
                  onChange={(e) => setTitle(e.target.value)}
                />
              </div>

              <div className="field">
                <label htmlFor="modal-video-desc">وصف مختصر (اختياري)</label>
                <input
                  id="modal-video-desc"
                  type="text"
                  placeholder="نبذة قصيرة تظهر في مكتبة الفيديو"
                  value={description}
                  onChange={(e) => setDescription(e.target.value)}
                />
              </div>

              <label className="checkbox-row">
                <input
                  type="checkbox"
                  checked={saveToLib}
                  onChange={(e) => setSaveToLib(e.target.checked)}
                />
                <span>حفظ الفيديو في مكتبة الويب ومزامنته مع تطبيق الموبايل</span>
              </label>

              {error && <p className="form-error">{error}</p>}

              <div className="modal-footer">
                <button type="button" className="btn-secondary" onClick={onClose}>
                  إلغاء
                </button>
                <button type="submit" id="btn-load-url-source" className="btn-primary">
                  تشغيل وتحرير الفترات
                </button>
              </div>
            </form>
          )}

          {tab === 'local' && (
            <div className="stack-form">
              <div className="field">
                <label htmlFor="modal-local-title">عنوان الفيديو (اختياري)</label>
                <input
                  id="modal-local-title"
                  type="text"
                  placeholder="سيتم استخدام اسم الملف تلقائياً إن تُرك فارغاً"
                  value={title}
                  onChange={(e) => setTitle(e.target.value)}
                />
              </div>

              <div className="local-options-grid">
                <label className="upload-dropzone">
                  <HardDrive size={26} />
                  <strong>تشغيل محلي فوري (بدون رفع)</strong>
                  <span>يعمل مباشرة من جهازك بسرعة فائقة مع كامل ميزات التخطي وتصدير XML</span>
                  <input
                    type="file"
                    accept="video/*,.mp4,.webm,.mov,.mkv"
                    onChange={(e) => handleLocalFile(e, false)}
                    hidden
                  />
                </label>

                <label className="upload-dropzone">
                  <UploadCloud size={26} />
                  <strong>{uploading ? 'جارٍ الرفع...' : 'رفع إلى مكتبة البث'}</strong>
                  <span>يُخزّن الفيديو على خادم المكتبة مع دعم البث المباشر للويب والموبايل</span>
                  <input
                    type="file"
                    accept="video/*,.mp4,.webm,.mov"
                    disabled={uploading}
                    onChange={(e) => handleLocalFile(e, true)}
                    hidden
                  />
                </label>
              </div>

              {error && <p className="form-error">{error}</p>}
            </div>
          )}

          {tab === 'xml' && (
            <div className="stack-form">
              <label className="upload-dropzone">
                <FileCode2 size={28} />
                <strong>اختر ملف SafeSkip XML (.xml)</strong>
                <span>سيتم تحميل مصدر الفيديو وجميع الفترات الزمنية وإعدادات التخطي تلقائياً</span>
                <input
                  type="file"
                  accept=".xml,application/xml,text/xml"
                  onChange={handleXmlImport}
                  hidden
                />
              </label>
              <label className="checkbox-row">
                <input
                  type="checkbox"
                  checked={saveToLib}
                  onChange={(e) => setSaveToLib(e.target.checked)}
                />
                <span>إضافة الفيديو المستورد إلى المكتبة</span>
              </label>
              {error && <p className="form-error">{error}</p>}
            </div>
          )}
        </div>
      </div>
    </div>
  );
};
