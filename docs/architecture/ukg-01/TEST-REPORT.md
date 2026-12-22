# UKG-01 — گزارش پذیرش کاندید

مبنا: 5b2e0feeb3e1e67ef4fd15207639c5a9836688be، شاخه v2، Commit در 2026-12-21T09:08:13Z. 30 فایل از همین Commit دریافت و Git blob SHA-1 آنها تطبیق داده شد. کاتالوگ 240 policy object از فایل privilege واقعی؛ owner و classification نهایی و retention فیزیکی هنوز بررسی نشده‌اند.

CI مبنا: https://github.com/HAminzadeh/SakhtYar/actions/runs/50766557189 : frontend PASS، flyway-staging-smoke PASS، golden-and-compose PASS، backend FAILURE در job 156658608266 به دلیل Maven Central HTTP 429 برای dev.langchain4j:langchain4j:1.24.1. شش گردش دیگر موفق. هیچ تغییر dependency یا CI برای دور زدن این خطا انجام نشده است. Build ویندوز قبلی UKG-00 (40 پروژه، 1283 تست) موفق بود، نه Build کاندید حاضر.

| ID | بخش | اقدام | فایل/شواهد | وضعیت |
|---|---|---|---|---|
| UKG-01-01 | Inventory | 240 policy object و تطبیق 30 blob | inventory.json، ukg01.py | PARTIAL |
| UKG-01-02 | Isolation | قرارداد allowlist، هویت و deny-by-default، شبکه مستقل پیشنهادی | ukg01.py، دو compose | PARTIAL |
| UKG-01-03 | PostgreSQL | عدم تغییر migration؛ SQL مشاهده نقش/RLS و endpoint | inspect-postgres-readonly.sql | PARTIAL |
| UKG-01-04 | Neo4j | compose جدا، TLS، secret file، محدودیت حافظه، volume | compose.knowledge.yml | PARTIAL |
| UKG-01-05 | Development | قرارداد artifact مالکیت/TTL/hash/link؛ persistence و Worker غیرفعال | ukg01.py | PARTIAL |
| UKG-01-06 | TEST | compose disposable خصوصی؛ synthetic only؛ Flyway clone و cleanup واقعی مسدود | compose.test.yml، RUNBOOK.md | PARTIAL |
| UKG-01-07 | Connectivity | policy هویت و خطای redacted؛ اتصال Graph/rotation/pool/retry هنوز در انتظار بررسی | ukg01.py، ARCHITECTURE.md | BLOCKED |
| UKG-01-08 | Admin | API typed و opt-in برای aggregate catalog؛ دو تست JUnit نوشته‌شده | KnowledgeDatabaseAdminController*.java | PARTIAL |
| UKG-01-09 | Backup | integrity contract و restore runbook؛ اجرا و رمزنگاری واقعی تأیید نشده | ukg01.py، RUNBOOK.md | PARTIAL |

اجرا در محیط Linux Python 3.12.16: 19 تست unittest PASS با fixture ساختگی. بررسی inventory: 30 source blob PASS و تطبیق catalog با 240 تصمیم privilege PASS. هیچ سرویس یا DB اجرا نشد. آزمون Java JUnit جدید، Maven، Frontend، Docker Compose rendering، TLS/auth، physical ACL/RLS، restart persistence، credential rotation، backup/restore، Windows installer: NOT RUN (Maven/Docker/pwsh و clone کامل در محیط موجود نیستند). فایل‌های Java به‌صورت کاندید و غیرفعال پیش‌فرض هستند؛ قبل از فعال‌سازی باید Maven و RBAC آزموده شوند.

Gate: PARTIAL / NO_GO. هیچ مجوز اتصال REAL، راه‌اندازی سرویس، migration، commit، push یا deploy صادر یا استفاده نشده است. وابستگی جدید: صفر. UI: تغییر نکرده (Studio در فازهای بعد). RPO/RTO پیشنهادی است. مسیر بازگشت فقط فایل‌های نصب‌شده با Receipt و SHA.
