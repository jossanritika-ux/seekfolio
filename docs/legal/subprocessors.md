# Service providers

**Effective date:** 2026-12-27 **Contact:** privacy@seekfolio.org

SeekFolio runs on free service tiers. These are the providers that can see data, and what each one sees. This
page is updated **before** a new provider receives personal data.

| Provider | What it does | Personal data it can see | Location |
| --- | --- | --- | --- |
| Cloudflare | Serves the website's pages, files and HTTPS, and passes `/api` requests to the application host; **and** counts page views, with no cookie and no identifier that links one visit to another | Network addresses and which pages are requested | United States and its global network |
| Render | Runs the application | Everything the app handles while serving a request | Oregon, United States |
| Neon | Stores accounts and saved state | Everything in the database | Oregon, United States |
| Brevo (a company based in France) | Delivers the sign-in emails you request and, if you switch them on, job alert emails | The recipient's email address and the content of the message; alert emails list job titles, companies and links | France (the company's home country) |
| Google (Google LLC) | Fonts and some company logos load from Google's servers on every page; **and** "Continue with Google" sign-in, only if you choose it | For fonts and logos: your network address and which page you are viewing. For sign-in: Google sees that you sign in to SeekFolio, and SeekFolio receives your verified email and stable Google identifier | United States and other Google locations |
| Microsoft (Microsoft Corporation) | Microsoft Clarity: website analytics — heatmaps and session recordings — **only if you allow analytics**. Nothing is loaded or sent until you do | Your network address, from which Clarity derives an approximate region; your browser and screen size; which pages you view; and your clicks, scrolling and mouse movement, as a replay of the visit. Input-box contents are masked, so the sign-in email address is not captured | United States and other Microsoft locations |
| Porkbun | Domain registration and DNS | No user data; DNS queries only | United States |

**Not used:** advertising networks, social-media pixels, payment processors, AI model providers.

**Not active** (never switched on without updating this page and the [Privacy Notice](privacy-policy.md)
first): Hunter, a verified-email lookup for recruiters. It is disabled in configuration
(`seekfolio.contacts.enabled=false`).

Each provider operates under its own published terms, which limit it to providing its service.
