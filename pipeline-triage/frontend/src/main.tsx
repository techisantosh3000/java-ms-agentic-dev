import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import { SessionGate } from './SessionGate';
import './styles.css';

createRoot(document.getElementById('root')!).render(
  <BrowserRouter>
    <SessionGate />
  </BrowserRouter>,
);
