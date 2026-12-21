# Job content and takedown policy

> **DRAFT for legal review.** Facts from `seekfolio-api/.../ingest/README.md`.

## Where listings come from

SeekFolio reads job postings that employers publish on the **public** application systems they use (Greenhouse, Ashby,
Lever, Workday and similar). We:

- read only what the employer's board makes public, through its public job-board interface;
- identify ourselves honestly, honour each site's `robots.txt`, limit request rates, back off when a site is slow, and
  never log in to, or bypass any protection of, any site;
- show a listing's title, location, pay (as stated), description text and the **link to apply on the employer's own
  site**, and credit the company; we do not apply on your behalf;
- remove listings we find closed, and delete closed listings 60 days after they close.

## Accuracy

Listings are copied automatically and may be wrong or stale. Always confirm on the employer's site.

## Employer or rights-holder requests

If you represent an employer or hold the rights to a posting and want it changed or removed from SeekFolio, or want your
company's board excluded from collection, write to `takedown@[DOMAIN]` with:

1. your name, role and how to reach you (use a company email address);
2. the company and the listing links, or "all listings of [company]";
3. what you want (remove, correct, stop collecting);
4. for a copyright claim: identify the work, state your good-faith belief that the use is not authorized, and state
   under penalty of perjury (United States) that the information is accurate and you are the rights-holder or its agent.

We aim to act within **2 business days** and will confirm by reply. Removing a company adds it to a "do not collect"
list in our configuration, so it is not re-added on the next crawl. We may ask for verification of your authority.
Repeat misuse of this process may be refused.

`[Counsel: consider registering a DMCA agent with the US Copyright Office if user-generated public content is ever added;
today SeekFolio hosts none, so it is not strictly required. Review the terms of use of each job-board provider
and of each large employer, and the legal position on collecting public pages in each country.]`

## Personal data inside listings

Listings sometimes contain a recruiter's name or contact. We do not search for, build, or sell contact lists from listings.
A person named in a listing may ask us to remove their details at the same address.
