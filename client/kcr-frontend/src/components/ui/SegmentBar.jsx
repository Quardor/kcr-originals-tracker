const SEGMENTS = 24;

/** Полоса из 24 делений: заполненная часть — доля (ratio) от 0 до 1. */
export default function SegmentBar({ ratio }) {
  const filled = Math.round(ratio * SEGMENTS);
  return (
    <div className="segment-bar" aria-hidden="true">
      {Array.from({ length: SEGMENTS }, (_, i) => (
        <span key={i} className={i < filled ? 'is-filled' : ''} />
      ))}
    </div>
  );
}
