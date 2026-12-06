import { useEffect } from 'react';
import './Modal.css';

/**
 * Переиспользуемая модалка: затемнённый overlay (клик — закрыть), диалог по центру,
 * Esc — закрыть. Содержимое передаётся children.
 *
 * @param {object} props
 * @param {string} props.title заголовок диалога
 * @param {function} props.onClose закрытие (крестик, Esc, клик по overlay)
 * @param {*} props.children содержимое диалога
 * @param {string} [props.width] ширина диалога CSS-значением (по умолчанию — из CSS)
 */
export default function Modal({ title, onClose, children, width }) {
  useEffect(() => {
    const onKeyDown = (event) => {
      if (event.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [onClose]);

  return (
    <div
      className="modal-overlay"
      onClick={(event) => {
        if (event.target === event.currentTarget) onClose();
      }}
    >
      <div className="modal-dialog" style={width ? { width } : undefined} role="dialog" aria-modal="true" aria-label={title}>
        <div className="modal-head">
          <h2>{title}</h2>
          <button type="button" className="modal-close" aria-label="Закрыть" onClick={onClose}>
            ×
          </button>
        </div>
        {children}
      </div>
    </div>
  );
}
