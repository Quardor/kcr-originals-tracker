import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
// Только кириллица и латиница — остальные подмножества шрифта в интерфейсе не нужны.
import '@fontsource/roboto/latin-400.css';
import '@fontsource/roboto/latin-500.css';
import '@fontsource/roboto/latin-700.css';
import '@fontsource/roboto/cyrillic-400.css';
import '@fontsource/roboto/cyrillic-500.css';
import '@fontsource/roboto/cyrillic-700.css';
import '@fontsource/roboto-mono/latin-400.css';
import '@fontsource/roboto-mono/latin-500.css';
import '@fontsource/roboto-mono/cyrillic-400.css';
import '@fontsource/roboto-mono/cyrillic-500.css';
import App from './App';
import ErrorBoundary from './components/ErrorBoundary/ErrorBoundary';
import './styles/index.css';

createRoot(document.getElementById('root')).render(
  <StrictMode>
    <ErrorBoundary>
      <App />
    </ErrorBoundary>
  </StrictMode>
);
