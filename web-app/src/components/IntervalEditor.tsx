import React, { useState, useEffect } from 'react';
import {
  Plus,
  Trash2,
  Download,
  Upload,
  Code2,
  Copy,
  Check,
  Play,
  Eye,
  VolumeX,
  FastForward,
} from 'lucide-react';
import {
  ACTION_META,
  CATEGORY_META,
  type Severity,
  type SkipAction,
  type SkipCategory,
  type SkipInterval,
  type VideoProject,
} from '../types/safeskip';
import {
  downloadXmlFile,
  formatTimecode,
  parseTimecode,
  serializeToSafeSkipXml,
} from '../utils/xml';

interface IntervalEditorProps {
  project: VideoProject;
  currentTime: number;
  draftStart: number | null;
  draftEnd: number | null;
  onDraftStartChange: (val: number | null) => void;
  onDraftEndChange: (val: number | null) => void;
  onAddInterval: (interval: SkipInterval) => void;
  onToggleInterval: (id: string) => void;
  onDeleteInterval: (id: string) => void;
  onSeekTo: (seconds: number) => void;
  onImportXmlText: (xml: string) => void;
}

export const IntervalEditor: React.FC<IntervalEditorProps> = ({
  project,
  currentTime,
  draftStart,
  draftEnd,
  onDraftStartChange,
  onDraftEndChange,
  onAddInterval,
  onToggleInterval,
  onDeleteInterval,
  onSeekTo,
  onImportXmlText,
}) => {
  const [activeTab, setActiveTab] = useState<'editor' | 'xml'>('editor');
  const [startInput, setStartInput] = useState('00:00.0');
  const [endInput, setEndInput] = useState('00:10.0');
  const [category, setCategory] = useState<SkipCategory>('sensitive');
  const [action, setAction] = useState<SkipAction>('skip');
  const [severity, setSeverity] = useState<Severity>('high');
  const [label, setLabel] = useState('');
  const [formError, setFormError] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);

  useEffect(() => {
    if (draftStart !== null) {
      setStartInput(formatTimecode(draftStart, true));
    }
  }, [draftStart]);

  useEffect(() => {
    if (draftEnd !== null) {
      setEndInput(formatTimecode(draftEnd, true));
    }
  }, [draftEnd]);

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setFormError(null);
    const startSec = parseTimecode(startInput);
    const endSec = parseTimecode(endInput);

    if (startSec === null || endSec === null) {
      setFormError('صيغة الوقت غير صحيحة. استخدم الصيغة 01:25.0 أو الثواني مباشرة.');
      return;
    }
    if (endSec <= startSec) {
      setFormError('وقت النهاية يجب أن يكون أكبر من وقت البداية.');
      return;
    }

    onAddInterval({
      id: `int_${Date.now()}`,
      start: Number(startSec.toFixed(3)),
      end: Number(endSec.toFixed(3)),
      category,
      action,
      severity,
      label: label.trim() || CATEGORY_META[category].label,
      enabled: true,
    });

    setLabel('');
    onDraftStartChange(null);
    onDraftEndChange(null);
  };

  const xmlPreview = serializeToSafeSkipXml(project);

  const handleCopyXml = async () => {
    try {
      await navigator.clipboard.writeText(xmlPreview);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1800);
    } catch {
      // Ignore clipboard failure in restricted context
    }
  };

  const handleXmlFileChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      if (typeof reader.result === 'string') {
        onImportXmlText(reader.result);
      }
    };
    reader.readAsText(file);
    e.target.value = '';
  };

  const sortedIntervals = [...project.intervals].sort((a, b) => a.start - b.start);

  return (
    <aside className="studio-panel" id="interval-editor-panel">
      <div className="panel-tabs">
        <button
          type="button"
          className={`panel-tab ${activeTab === 'editor' ? 'active' : ''}`}
          onClick={() => setActiveTab('editor')}
        >
          <span>فترات التخطي ({project.intervals.length})</span>
        </button>
        <button
          type="button"
          className={`panel-tab ${activeTab === 'xml' ? 'active' : ''}`}
          onClick={() => setActiveTab('xml')}
        >
          <Code2 size={15} />
          <span>ملف XML</span>
        </button>
      </div>

      {activeTab === 'editor' ? (
        <div className="panel-body">
          <form className="interval-form" onSubmit={handleSubmit}>
            <div className="form-grid-2">
              <div className="field">
                <label htmlFor="input-start-time">وقت البداية</label>
                <div className="time-input-row">
                  <input
                    id="input-start-time"
                    type="text"
                    dir="ltr"
                    value={startInput}
                    onChange={(e) => {
                      setStartInput(e.target.value);
                      onDraftStartChange(parseTimecode(e.target.value));
                    }}
                  />
                  <button
                    type="button"
                    className="btn-mini-capture"
                    onClick={() => onDraftStartChange(currentTime)}
                    title="التقاط الزمن الحالي"
                  >
                    الآن
                  </button>
                </div>
              </div>

              <div className="field">
                <label htmlFor="input-end-time">وقت النهاية</label>
                <div className="time-input-row">
                  <input
                    id="input-end-time"
                    type="text"
                    dir="ltr"
                    value={endInput}
                    onChange={(e) => {
                      setEndInput(e.target.value);
                      onDraftEndChange(parseTimecode(e.target.value));
                    }}
                  />
                  <button
                    type="button"
                    className="btn-mini-capture"
                    onClick={() => onDraftEndChange(currentTime)}
                    title="التقاط الزمن الحالي"
                  >
                    الآن
                  </button>
                </div>
              </div>
            </div>

            <div className="form-grid-2">
              <div className="field">
                <label htmlFor="select-category">التصنيف</label>
                <select
                  id="select-category"
                  value={category}
                  onChange={(e) => setCategory(e.target.value as SkipCategory)}
                >
                  {(Object.keys(CATEGORY_META) as SkipCategory[]).map((cat) => (
                    <option key={cat} value={cat}>
                      {CATEGORY_META[cat].label}
                    </option>
                  ))}
                </select>
              </div>

              <div className="field">
                <label htmlFor="select-action">الإجراء عند التشغيل</label>
                <select
                  id="select-action"
                  value={action}
                  onChange={(e) => setAction(e.target.value as SkipAction)}
                >
                  {(Object.keys(ACTION_META) as SkipAction[]).map((act) => (
                    <option key={act} value={act}>
                      {ACTION_META[act].label}
                    </option>
                  ))}
                </select>
              </div>
            </div>

            <div className="form-grid-2">
              <div className="field">
                <label htmlFor="input-label">وصف الفترة (اختياري)</label>
                <input
                  id="input-label"
                  type="text"
                  placeholder="مثال: إعلان منتصف الحلقة"
                  value={label}
                  onChange={(e) => setLabel(e.target.value)}
                />
              </div>

              <div className="field">
                <label htmlFor="select-severity">مستوى الحساسية</label>
                <select
                  id="select-severity"
                  value={severity}
                  onChange={(e) => setSeverity(e.target.value as Severity)}
                >
                  <option value="low">منخفض</option>
                  <option value="medium">متوسط</option>
                  <option value="high">مرتفع</option>
                </select>
              </div>
            </div>

            {formError && <p className="form-error">{formError}</p>}

            <button type="submit" id="btn-add-interval" className="btn-primary full-width">
              <Plus size={16} />
              <span>إضافة فترة التخطي</span>
            </button>
          </form>

          <div className="intervals-list-header">
            <h3>الفترات المسجّلة</h3>
            <span className="muted-text">اضغط على أي فترة لمعاينة التخطي قبلها بثانيتين</span>
          </div>

          <div className="intervals-list">
            {sortedIntervals.length === 0 ? (
              <div className="empty-intervals">
                لا توجد فترات مسجلة بعد. استخدم زري [I] و [O] أثناء المشاهدة لتحديد الفترات بسرعة.
              </div>
            ) : (
              sortedIntervals.map((iv) => {
                const meta = CATEGORY_META[iv.category];
                return (
                  <div
                    key={iv.id}
                    className={`interval-row ${iv.enabled ? '' : 'is-disabled'}`}
                  >
                    <span
                      className="interval-color-bar"
                      style={{ backgroundColor: meta.color }}
                    />

                    <div className="interval-row-main">
                      <div className="interval-row-top">
                        <strong>{iv.label || meta.label}</strong>
                        <span
                          className="cat-pill"
                          style={{ color: meta.color, backgroundColor: meta.bg }}
                        >
                          {meta.label}
                        </span>
                      </div>
                      <div className="interval-row-meta">
                        <span className="text-mono" dir="ltr">
                          {formatTimecode(iv.start, true)} → {formatTimecode(iv.end, true)}
                        </span>
                        <span className="action-tag">
                          {iv.action === 'skip' && <FastForward size={12} />}
                          {iv.action === 'mute' && <VolumeX size={12} />}
                          {iv.action === 'blur' && <Eye size={12} />}
                          {ACTION_META[iv.action].label}
                        </span>
                      </div>
                    </div>

                    <div className="interval-row-actions">
                      <button
                        type="button"
                        className="icon-btn"
                        title="معاينة التخطي"
                        onClick={() => onSeekTo(Math.max(0, iv.start - 2))}
                      >
                        <Play size={14} />
                      </button>
                      <input
                        type="checkbox"
                        checked={iv.enabled}
                        onChange={() => onToggleInterval(iv.id)}
                        title="تفعيل / تعطيل الفترة"
                      />
                      <button
                        type="button"
                        className="icon-btn danger"
                        title="حذف الفترة"
                        onClick={() => onDeleteInterval(iv.id)}
                      >
                        <Trash2 size={14} />
                      </button>
                    </div>
                  </div>
                );
              })
            )}
          </div>
        </div>
      ) : (
        <div className="panel-body xml-tab-body">
          <div className="xml-actions-bar">
            <button
              type="button"
              id="btn-export-xml"
              className="btn-primary"
              onClick={() => downloadXmlFile(project)}
            >
              <Download size={15} />
              <span>تصدير ملف XML</span>
            </button>

            <label className="btn-secondary file-trigger">
              <Upload size={15} />
              <span>استيراد XML</span>
              <input
                type="file"
                accept=".xml,application/xml,text/xml"
                onChange={handleXmlFileChange}
                hidden
              />
            </label>

            <button type="button" className="btn-secondary" onClick={handleCopyXml}>
              {copied ? <Check size={15} /> : <Copy size={15} />}
              <span>{copied ? 'تم النسخ' : 'نسخ'}</span>
            </button>
          </div>

          <pre className="xml-code-viewer" dir="ltr">
            <code>{xmlPreview}</code>
          </pre>
        </div>
      )}
    </aside>
  );
};
