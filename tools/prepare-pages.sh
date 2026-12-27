#!/bin/sh
# Copies the site into dist/ for upload to Cloudflare Pages, leaving out the prototype pages
# (docs/deployment/infra-setup.md section 6). Then, from the repository root, so that functions/ is included:
#   npx wrangler pages deploy dist --project-name <name>
set -eu
cd "$(dirname "$0")/.."

node tools/build-legal.mjs
node tools/build-legal.mjs --publish-check

rm -rf dist
cp -R seekfolio-site dist
cd dist
rm bubbles-lab.html bubbles-lab.css bubbles-lab.js \
   hero-prototype.html hero-prototype.js \
   portal-lab.html portal-lab.css portal-lab.js portal-sim.js \
   walk-lab.html walk-lab.css walk-lab.js walk-narrative.js 2>/dev/null || true
rm -rf tests
find . -name .DS_Store -delete

# Without a 404.html, Pages answers every unknown address with the home page and status 200.
printf '%s\n' '<!doctype html><meta charset="utf-8"><title>Page not found — SeekFolio</title>' \
  '<h1>Page not found</h1><p><a href="/">Go to SeekFolio</a></p>' > 404.html

# Every module still imported must exist in the copy.
missing=0
for f in $(grep -rhoE "(from|import) *\(? *[\"']\./[^\"']+[\"']" ./*.js ./*.html | sed -E "s/.*[\"']\.\/([^\"']+)[\"']/\1/" | sort -u); do
  [ -f "$f" ] || { echo "missing: $f" >&2; missing=1; }
done
[ "$missing" = 0 ] || exit 1
echo "dist/ is ready"
