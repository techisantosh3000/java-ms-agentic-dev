import { useCallback, useEffect, useMemo, useState } from 'react';
import { createApi, loadSession, LOGIN_URL, type Session, signOut } from './api';
import { App } from './App';

const leaveFor = (url: string) => window.location.assign(url);

/**
 * Holds everything the browser knows about the signed-in user. A 401 from the BFF drops it, which unmounts the
 * application with all its page data, and sends the user to the sign-in route.
 */
export function SessionGate({ navigate = leaveFor }: { navigate?: (url: string) => void }) {
  const [session, setSession] = useState<Session>();
  const [ended, setEnded] = useState(false);
  const [error, setError] = useState('');

  const endSession = useCallback(() => {
    setSession(undefined);
    setEnded(true);
    navigate(LOGIN_URL);
  }, [navigate]);
  const api = useMemo(() => createApi(endSession), [endSession]);

  useEffect(() => {
    let current = true;
    loadSession(endSession).then(
      (loaded) => current && setSession(loaded),
      (failure: Error) => current && setError(failure.message),
    );
    return () => {
      current = false;
    };
  }, [endSession]);

  if (ended) return <p role="status">Your session has ended. Signing in again…</p>;
  if (error) {
    return (
      <main>
        <p role="alert">Sign-in failed: {error}</p>
        <a href="/">Try again</a>
      </main>
    );
  }
  if (!session) return <p>Loading…</p>;
  return (
    <App
      api={api}
      username={session.username}
      roles={session.roles}
      onSignOut={() => void signOut().then(() => navigate('/?signed-out'))}
    />
  );
}
