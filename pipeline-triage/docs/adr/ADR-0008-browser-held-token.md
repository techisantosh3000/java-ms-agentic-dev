# ADR-0008: Browser-held access token (public PKCE client)

**Status:** Superseded by ADR-0006

## Context
The first UI called the BFF with a token it obtained itself.

## Options considered
1. Public client with PKCE in the browser.
2. Server-side session.

## Decision
Option 1 (initial version).

## Consequences
- Simple, stateless BFF, but the token was readable by page scripts. Removed from the code.
