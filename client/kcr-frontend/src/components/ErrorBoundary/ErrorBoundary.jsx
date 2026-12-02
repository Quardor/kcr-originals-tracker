import { Component } from 'react';
import './ErrorBoundary.css';

/** Граница ошибок рендера: вместо белого экрана показывает сообщение и кнопку перезагрузки. */
export default class ErrorBoundary extends Component {
  state = { error: null };

  static getDerivedStateFromError(error) {
    return { error };
  }

  componentDidCatch(error, info) {
    // eslint-disable-next-line no-console
    console.error('Ошибка рендера:', error, info.componentStack);
  }

  render() {
    if (!this.state.error) return this.props.children;
    return (
      <div className="error-boundary" role="alert">
        <h1>Что-то пошло не так</h1>
        <p>Интерфейс столкнулся с неожиданной ошибкой. Данные не потеряны — попробуйте перезагрузить страницу.</p>
        <button type="button" className="btn btn-primary" onClick={() => window.location.reload()}>
          Перезагрузить
        </button>
      </div>
    );
  }
}
