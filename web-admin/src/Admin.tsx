/**
 * Moderation console.
 *
 * Design intent: keep a human in the loop for distress. The queue sorts
 * self-harm reports first, because those are the ones where replying fast
 * actually matters. Nothing here reveals a user's real identity — moderators act
 * on a pseudonym and an opaque id, which is the whole point.
 */
import { useCallback, useEffect, useState } from 'react';
import { api } from './api';
import type { ReportRow } from './protocol';

const REASON_AR: Record<string, string> = {
  self_harm: 'خطر على النفس',
  harassment: 'تنمر / تحرش',
  hate: 'كراهية',
  sexual: 'محتوى جنسي',
  violence: 'عنف',
  spam: 'سبام',
  other: 'أخرى',
};

export function Admin() {
  const [token, setToken] = useState(() => sessionStorage.getItem('hamama.adminToken') ?? '');
  const [status, setStatus] = useState('open');
  const [reports, setReports] = useState<ReportRow[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);

  const load = useCallback(async () => {
    if (!token) return;
    setLoading(true);
    setError(null);
    try {
      const res = await api.adminReports(token, status);
      setReports(res.reports);
      sessionStorage.setItem('hamama.adminToken', token);
    } catch (e) {
      setError(
        String(e).includes('401')
          ? 'التوكن غلط. المفروض تطابق ADMIN_TOKEN في إعدادات السيرفر.'
          : 'مش قادر أجيب البلاغات دلوقتي.',
      );
      setReports([]);
    } finally {
      setLoading(false);
    }
  }, [token, status]);

  useEffect(() => {
    void load();
  }, [load]);

  const act = async (r: ReportRow, action: 'hide' | 'remove' | 'dismiss') => {
    try {
      if (action === 'dismiss') {
        await api.adminSetReport(token, r.id, 'dismissed');
      } else {
        await api.adminModerate(token, r.messageId, action);
        await api.adminSetReport(token, r.id, 'actioned');
      }
      await load();
    } catch {
      setError('الإجراء فشل. جرّب تاني.');
    }
  };

  return (
    <div className="admin">
      <h2>طابور المراجعة</h2>
      <p className="hint">
        الرسائل اللي فيها خطر على النفس بتظهر الأول. القرار بيد إنسان — إحنا مش بنخفي
        حاجة أوتوماتيك.
      </p>

      <div className="admin-token">
        <input
          type="password"
          value={token}
          onChange={(e) => setToken(e.target.value)}
          placeholder="ADMIN_TOKEN"
          aria-label="توكن الإدارة"
        />
        <button className="btn-sm" onClick={() => void load()}>تحديث</button>
        <select
          value={status}
          onChange={(e) => setStatus(e.target.value)}
          className="btn-sm"
          aria-label="حالة البلاغات"
        >
          <option value="open">مفتوح</option>
          <option value="reviewing">تحت المراجعة</option>
          <option value="actioned">تم الإجراء</option>
          <option value="dismissed">مرفوض</option>
          <option value="all">الكل</option>
        </select>
      </div>

      {error && <div className="banner error">{error}</div>}
      {loading && <p className="empty">بنجيب…</p>}
      {!loading && reports.length === 0 && !error && (
        <p className="empty">مفيش بلاغات في الحالة دي. المكان هادي.</p>
      )}

      {reports.map((r) => (
        <div key={r.id} className={`report${r.reason === 'self_harm' ? ' priority' : ''}`}>
          <div className="report-head">
            <span className={`tag${r.reason === 'self_harm' ? ' hi' : ''}`}>
              {REASON_AR[r.reason] ?? r.reason}
            </span>
            <span className="tag muted">{r.authorPseudonym ?? 'مجهول'}</span>
            <span className="tag muted">
              {new Date(r.createdAt).toLocaleString('ar-EG', {
                month: 'short',
                day: 'numeric',
                hour: '2-digit',
                minute: '2-digit',
              })}
            </span>
            {r.note?.startsWith('auto:') && <span className="tag muted">كشف تلقائي</span>}
          </div>
          <div className="quote">{r.messageExcerpt ?? '—'}</div>
          <div className="report-actions">
            <button className="btn-sm" onClick={() => void act(r, 'hide')}>إخفاء</button>
            <button className="btn-sm danger" onClick={() => void act(r, 'remove')}>حذف</button>
            <button className="btn-sm" onClick={() => void act(r, 'dismiss')}>مش مخالفة</button>
          </div>
        </div>
      ))}
    </div>
  );
}
