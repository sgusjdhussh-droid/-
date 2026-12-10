/**
 * First-run explainer. This screen is the product's promise and its safety brief
 * in one page: what Hamama is, what it deliberately does not collect, and how to
 * behave. Users tap through it once and land straight in the room.
 */
import type { Lobby } from './protocol';

export function Intro({
  lobby,
  busy,
  error,
  onEnter,
}: {
  lobby: Lobby | null;
  busy: boolean;
  error: string | null;
  onEnter: () => void;
}) {
  const intro = lobby?.intro;

  return (
    <div className="intro">
      <div className="intro-inner">
        <p className="eyebrow">مجهول · آمن · بلا حكم</p>
        <h2>{intro?.taglineAr ?? 'مكان تتكلم فيه من غير ما حد يعرف مين انت.'}</h2>
        <p className="lede">
          حمامة غرفة واحدة مفتوحة للكل. مفيش أسماء ولا أرقام ولا ملف شخصي. اللي في دماغك
          بتقوله، واللي حواليك يسمعوك ويساعدوك.
        </p>

        <ol className="steps">
          {(intro?.stepsAr ?? [
            'مفيش اسم ولا رقم ولا إيميل — انت اسم مستعار بس.',
            'مكان واحد مفتوح للكل، بتتكلم وتسمع.',
            'مافيش تسجيل ولا أرشيف شخصي.',
          ]).map((step, i) => (
            <li key={i}>
              <span className="n">{i + 1}</span>
              <span>{step}</span>
            </li>
          ))}
        </ol>

        {intro?.rulesAr && intro.rulesAr.length > 0 && (
          <div className="rules">
            <strong>قبل ما تدخل</strong>
            <ul>
              {intro.rulesAr.map((rule, i) => (
                <li key={i}>{rule}</li>
              ))}
            </ul>
          </div>
        )}

        {error && <div className="banner error" style={{ margin: '0 0 14px' }}>{error}</div>}

        <button className="cta" onClick={onEnter} disabled={busy}>
          {busy ? 'بنجهّز الغرفة…' : 'ادخل الغرفة'}
        </button>
        <p className="cta-note">
          بالدخول انت موافق على إنك بتتكلم مع ناس مجهولة — متشاركش أي بيانات شخصية.
        </p>
      </div>
    </div>
  );
}
