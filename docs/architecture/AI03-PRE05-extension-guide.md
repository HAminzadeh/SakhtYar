# راهنمای توسعه ماژول، Agent و Capability پس از PRE-05

این راهنما فقط مرزهای موجود را توصیف می‌کند. نمونه‌ها مجوز فعال‌سازی production ایجاد نمی‌کنند.

## 1. پیش از تغییر

1. HEAD واقعی `v2`، مالک ماژول، POM و call siteهای واقعی را بررسی کن.
2. از ماژول موجود استفاده کن؛ ماژول موازی برای مسئولیت موجود نساز.
3. پیش از تغییر POM، Git blob، SHA-256، encoding و dependency tree را ثبت کن.
4. تغییرات domain، migration، API و UI فقط در محدوده مصوب همان بسته انجام شوند.

## 2. افزودن رفتار Domain

- منطق مالی، شهرسازی، ضوابط، ارزش‌گذاری، feasibility و تصمیم‌های دارای اثر واقعی در Java/Domain Service قطعی باقی می‌مانند.
- Agent فقط orchestration، استخراج پیشنهادی و توضیح انجام می‌دهد؛ محاسبه بیزینسی موازی نسازد.
- `FeasibilityService` واقعی در `analysis` است؛ `feasibility` را بدون تصمیم معماری به مالک سرویس تبدیل نکن.
- برای دسترسی به پرونده، Case ACL و ownership مرجع‌اند؛ شناسه XML یا header اثبات مجوز نیست.

## 3. افزودن Agent موجود

- Agent جدید را فقط پس از اثبات نیاز و مالکیت به `agents` اضافه کن.
- از `AgentBus`, `AgentRegistry`, `AgentExecutionContext`, `AgentDataAdmission` و conversation ownership موجود استفاده کن.
- ورودی را bounded و immutable کن؛ خروجی/نتیجه ذخیره‌شده را پس از عملیات طولانی دوباره با ACL معتبر بررسی کن.
- `ROLE_TESTER` نباید به provider واقعی، DB واقعی، remote tools یا cloud دسترسی داشته باشد.
- مسیر legacy موجود PersianAgent/AiGateway به‌عنوان پذیرش معماری جدید تلقی نشود؛ direct LLM call جدید اضافه نکن.

## 4. افزودن قرارداد XML

1. پیام را در `agent-contracts` و XSD محلی XSD 1.0 تعریف کن.
2. QName، namespace، version دقیق و direction را ثبت کن.
3. فقط schema resource allowlisted و classpath resolver استفاده کن؛ `DOCTYPE`, DTD, external entity, XInclude, remote schema و wildcard باز ممنوع.
4. محدودیت بایت/عمق/عنصر/attribute/text را قبل و هنگام parse رعایت کن.
5. fixture مثبت، malformed، unknown version/namespace، decimal precision، unit، conflict و authorization-negative بساز.
6. immutable typed DTO و `BigDecimal` استفاده کن؛ raw XML یا prompt را log نکن.
7. schema validation را با semantic validation و ACL اشتباه نگیر.

## 5. افزودن Capability

- catalog entry به‌تنهایی اجرای capability را مجاز نمی‌کند.
- `AiCapabilityPort` قرارداد مستقل است؛ `ai-capabilities` در این HEAD runtime فعال ندارد.
- پیش از wiring باید caller، principal، case ACL، source/evidence, schema, mode, budget, deadline, cancellation, audit, idempotency, kill-switch و egress policy از سرور ساخته و اعتبارسنجی شوند.
- LLM فقط خروجی پیشنهادی type-limited می‌دهد؛ Java منشأ، واحد، ارز، scope، version و conflict را کنترل می‌کند.
- prompt آزاد، provider/endpoint/key، SDK یا LangChain4j در ماژول Domain ممنوع است.
- هیچ capability تا پذیرش مستقل default-enabled نشود.

## 6. تست و تحویل

- تست‌های مثبت/منفی، malformed, unknown, permission denied, anonymous, TESTER, cross-case, duplicate, timeout/cancel و failure/fallback را متناسب با تغییر اضافه کن.
- Maven dependency graph، full reactor, app compile, dependency tree و targeted regression verifier را اجرا کن.
- XML fixtures را خودکار validate کن؛ دقت مدل را از fixtureهای دستی استنتاج نکن.
- DB فقط disposable و با بررسی endpoint/database/account؛ هیچ migration روی REAL/shared DB اجرا نشود.
- Installer باید `SelfTest`, `Audit`, `DryRun`, `TestCandidate`, `ApplySource`, `Verify`, `Rollback` داشته باشد.
- هیچ commit/push، reset/clean یا تغییر دائمی ExecutionPolicy خودکار انجام نشود.
