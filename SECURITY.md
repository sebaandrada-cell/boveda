# Security policy

Bóveda stores people's private photos, so security reports matter more than anything else in this project.

## Reporting a vulnerability

Use GitHub's private reporting: **Security → Report a vulnerability** in this repository. Please don't open a public issue for security problems.

Include what you found, how to reproduce it and what an attacker could get. A proof of concept against a local backend (`cd backend && npm start`) is ideal. Please don't test against the production server or other people's accounts.

## What to expect

- This is a one-person project maintained in spare time. I aim to answer within 7 days.
- I'll tell you whether I can reproduce it and when a fix is likely.
- Once it's fixed and released, I'll credit you in the changelog unless you prefer otherwise.
- There is no bug bounty.

## Scope

Most interesting: anything that lets the server, another member or an outsider read photos or keys they shouldn't; flaws in the key distribution or recovery flow; ways to keep content after a deletion; authentication and authorization bugs in the backend.

Known limits that are documented in the README (no key verification between members, screenshots with a second camera) are not new findings, but ideas to fix them are welcome.
