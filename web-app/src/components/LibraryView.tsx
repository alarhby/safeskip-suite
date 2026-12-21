import React, { useMemo, useState } from 'react';
import { Play, Download, Trash2, Search, Film, Plus, ShieldCheck } from 'lucide-react';
import { SOURCE_META, type SourceType, type VideoProject } from '../types/safeskip';
import { downloadXmlFile, formatTimecode } from '../utils/xml';

interface LibraryViewProps {
  items: VideoProject[];
  activeId: string | null;
  onSelectVideo: (item: VideoProject) => void;
  onDeleteVideo: (id: string) => void;
  onOpenNewSource: () => void;
}

export const LibraryView: React.FC<LibraryViewProps> = ({
  items,
  activeId,
  onSelectVideo,
  onDeleteVideo,
  onOpenNewSource,
}) => {
  const [query, setQuery] = useState('');
  const [sourceFilter, setSourceFilter] = useState<SourceType | 'all'>('all');

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    return items.filter((item) => {
      const matchesSource = sourceFilter === 'all' || item.sourceType === sourceFilter;
      const matchesQuery =
        !q ||
        item.title.toLowerCase().includes(q) ||
        (item.description || '').toLowerCase().includes(q);
      return matchesSource && matchesQuery;
    });
  }, [items, query, sourceFilter]);

  return (
    <section className="library-section" id="video-library-view">
      <div className="library-toolbar">
        <div className="search-box">
          <Search size={16} />
          <input
            type="search"
            placeholder="ابحث في مكتبة الفيديو..."
            value={query}
            onChange={(e) => setQuery(e.target.value)}
          />
        </div>

        <div className="filter-pills">
          {(['all', 'mp4', 'hls', 'youtube', 'gdrive', 'local'] as const).map((type) => (
            <button
              key={type}
              type="button"
              className={`filter-pill ${sourceFilter === type ? 'active' : ''}`}
              onClick={() => setSourceFilter(type)}
            >
              {type === 'all' ? 'الكل' : SOURCE_META[type].label}
            </button>
          ))}
        </div>

        <button type="button" className="btn-primary" onClick={onOpenNewSource}>
          <Plus size={16} />
          <span>إضافة فيديو</span>
        </button>
      </div>

      {filtered.length === 0 ? (
        <div className="empty-library">
          <Film size={36} />
          <h3>لا توجد فيديوهات مطابقة</h3>
          <p>أضف رابط بث مباشر أو ملفاً محلياً أو استورد ملف XML لبناء مكتبتك.</p>
          <button type="button" className="btn-primary" onClick={onOpenNewSource}>
            إضافة أول فيديو
          </button>
        </div>
      ) : (
        <div className="library-grid">
          {filtered.map((item) => {
            const activeCount = item.intervals.filter((i) => i.enabled).length;
            return (
              <article
                key={item.id}
                className={`library-card ${activeId === item.id ? 'is-current' : ''}`}
              >
                <div
                  className="library-thumb"
                  onClick={() => onSelectVideo(item)}
                  role="button"
                  tabIndex={0}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter') onSelectVideo(item);
                  }}
                >
                  {item.thumbnail ? (
                    <img src={item.thumbnail} alt={item.title} loading="lazy" />
                  ) : (
                    <div className="library-thumb-fallback">
                      <Film size={32} />
                    </div>
                  )}
                  <span className="source-badge">{SOURCE_META[item.sourceType].label}</span>
                  {item.duration > 0 && (
                    <span className="duration-badge" dir="ltr">
                      {formatTimecode(item.duration)}
                    </span>
                  )}
                  <div className="thumb-play-overlay">
                    <Play size={22} />
                  </div>
                </div>

                <div className="library-card-body">
                  <h3>{item.title}</h3>
                  {item.description && <p className="library-card-desc">{item.description}</p>}

                  <div className="library-card-footer">
                    <span className="skip-count-tag">
                      <ShieldCheck size={14} />
                      <span>{activeCount} فترة تخطي</span>
                    </span>

                    <div className="library-card-actions">
                      <button
                        type="button"
                        className="btn-card-play"
                        onClick={() => onSelectVideo(item)}
                      >
                        تشغيل
                      </button>
                      <button
                        type="button"
                        className="icon-btn"
                        title="تحميل ملف XML"
                        onClick={() => downloadXmlFile(item)}
                      >
                        <Download size={15} />
                      </button>
                      <button
                        type="button"
                        className="icon-btn danger"
                        title="حذف من المكتبة"
                        onClick={() => onDeleteVideo(item.id)}
                      >
                        <Trash2 size={15} />
                      </button>
                    </div>
                  </div>
                </div>
              </article>
            );
          })}
        </div>
      )}
    </section>
  );
};
