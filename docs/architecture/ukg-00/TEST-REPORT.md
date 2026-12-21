# گزارش آزمون UKG-00 — Candidate 01 (2026-12-21)
مبنا: ff43f80a6fd52bfd3e69c169b49ef9b4df0dbbc3، Tree: 498bf74150cdd55fed652ebdc537a8f0f6fcb50d
روش: 110 فایل مرتبط از Commit دقیق با SHA-1 Git blob تطبیق داده شد. 3886 رکورد tree (شامل پوشه‌ها)، نه کلون محلی. محیط Linux، Python 3.12.16، Git 2.56.1، Java 21.0.13.1، Node 24.24.0؛ Maven و PowerShell موجود نبودند. انتقال Git مستقیم به علت اعتبارسنجی TLS ناموفق بود، بدون تضعیف TLS از API خواندنی استفاده شد.
* CI همان HEAD: https://github.com/HAminzadeh/SakhtYar/actions/runs/49621939306 — overall FAIL، backend PASS، frontend PASS، flyway-staging-smoke PASS، golden-and-compose FAIL.
* شکست دقیق job 152819308009: test_dryrun_never_live_migrate در tests/database/test_migration_lifecycle.py:59 در migration_lifecycle.py:430 با AttributeError: local_admin_mode. 19 تست، یک ERROR. همین خطا در snapshot قبل از تغییر بازتولید شد.
* اصلاح محدود fixture: local_admin_mode=False مطابق constructor، و assertions برای validate-only، role-policy، backup و clone. هیچ تغییر runtime/SQL/permission اعمال نشد.
* پس از اصلاح: `python3 -B -m unittest discover -s baseline/tests/database -p test_migration_lifecycle.py -v` — 19/19 PASS (آفلاین، fixture/mocks؛ دیتابیس واقعی اجرا نشد).
* `python3 -B -m unittest discover -s candidate/tests/ukg -v` — 9/9 PASS (مسیر ناامن، تکرار، delete، hash، preimage، DAG، Evidence، ابزار ناموجود، deterministic inventory روی repo مصنوعی، stale/branch/remote/access).
* بررسی گراف مستقیم POM: 39 فرزند reactor، 132 یال، بدون چرخه. 20 شناسه فاز در DAG پیشنهادی بررسی شد. نه effective POM و نه runtime bean graph.
* CI دیگر همان HEAD: 6 گردش موفق (offline/safety/readiness). شواهد فقط برای HEAD، نه candidate.
* Candidate full Maven reactor/effective POM/dependency-tree: NOT RUN؛ Maven و clone کامل در محیط موجود نیست.
* Candidate npm build / browser E2E: NOT RUN؛ clone کامل و lockfile نصب‌شده در محیط موجود نیست.
* Candidate disposable PostgreSQL/Flyway / physical ACL/REAL-TEST: NOT RUN. هیچ اتصال DB و اجرای سرویس واقعی انجام نشد.
* Windows PowerShell 5.1 installer Apply / rollback: NOT RUN، این محفظه Windows نیست.
* 48 خانواده سابق و 203 زیرفاز: BLOCKED؛ شناسه‌های دقیق مرجع در فایل ورودی ارائه نشده و وجود نام ماژول جای پذیرش نیست.
* Phase03 DevOps offline security contracts: skipped در CI به سبب خطای lifecycle؛ در Candidate NOT RUN، نیازمند سورس کامل و CI مجدد.
نتیجه: PARTIAL / NO_GO. رفع تست آفلاین به‌تنهایی تکمیل فاز یا سبز شدن CI را اثبات نمی‌کند.
