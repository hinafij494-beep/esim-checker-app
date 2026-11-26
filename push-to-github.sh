#!/bin/bash
# يرفع المشروع على GitHub بعد إنشاء الريبو hinafij494-beep/esim-checker-app
# (الريبو لازم يتعمل من المتصفح الأول — الـ GitHub App مبيقدرش ينشئ ريبوهات).
# الاستخدام: ./push-to-github.sh
set -e
cd "$(dirname "$0")"
if [ ! -d .git ]; then
  git init -b main
  git add .
  git commit -m "eSIM Code Checker v1.0 — check-only app (metadata check, no install)"
fi
git remote remove origin 2>/dev/null || true
git remote add origin https://github.com/hinafij494-beep/esim-checker-app.git
git branch -M main
git push -u origin main
echo "OK — pushed. Check Actions: https://github.com/hinafij494-beep/esim-checker-app/actions"
