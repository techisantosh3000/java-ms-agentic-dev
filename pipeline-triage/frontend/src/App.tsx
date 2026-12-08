import { Link, Route, Routes } from 'react-router-dom';
import type { Api } from './api';
import { IncidentDetail } from './pages/IncidentDetail';
import { IncidentList } from './pages/IncidentList';
import { IngestForm } from './pages/IngestForm';
import { isEngineer } from './roles';

interface Props {
  api: Api;
  username: string;
  roles: string[];
  onSignOut: () => void;
}

export function App({ api, username, roles, onSignOut }: Props) {
  const engineer = isEngineer(roles);
  return (
    <>
      <nav>
        <Link to="/">Incidents</Link>
        {engineer && <Link to="/ingest">Ingest failure</Link>}
        <span>{username}</span>
        <button onClick={onSignOut}>Sign out</button>
      </nav>
      <main>
        <Routes>
          <Route path="/" element={<IncidentList api={api} />} />
          <Route path="/incidents/:id" element={<IncidentDetail api={api} roles={roles} />} />
          <Route
            path="/ingest"
            element={engineer ? <IngestForm api={api} /> : <p>This page needs the ENGINEER role.</p>}
          />
          <Route path="*" element={<p>Page not found.</p>} />
        </Routes>
      </main>
    </>
  );
}
