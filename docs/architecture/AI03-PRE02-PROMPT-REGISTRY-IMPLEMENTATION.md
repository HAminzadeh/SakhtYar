# پیاده‌سازی Prompt Registry — AI-03 PRE-02

## دامنه این تغییر

این اصلاحیه از جداول موجود `ai_prompt` و `ai_prompt_version` استفاده می‌کند و هیچ جدول Prompt موازی ایجاد نمی‌کند. ماژول تاریخچه تعاملات Agent/LLM در این اصلاحیه ساخته نمی‌شود.

## تغییرات کد

- `AiPromptRegistryService` برای ایجاد نسخه DRAFT، انتقال به STAGING، انتشار PRODUCTION و بازیابی نسخه فعال اضافه شده است.
- محتوای Prompt با SHA-256 روی UTF-8 هش می‌شود و هنگام خواندن نسخه PRODUCTION دوباره بررسی می‌شود.
- تغییر محتوای نسخه پس از ایجاد در سطح PostgreSQL ممنوع می‌شود.
- برای هر Prompt حداکثر یک نسخه PRODUCTION مجاز است.
- عملیات ایجاد/Stage/Publish فقط با `AI_MANAGE` و خارج از `ROLE_TESTER` مجاز است.
- `created_by` و `activated_by` از Authentication سرور استخراج می‌شوند؛ مقدار `createdBy` درخواست کاربر برای انتساب هویت استفاده نمی‌شود.
- `PersianAgentPromptService` ابتدا نسخه PRODUCTION دارای Hash معتبر و سابقه انتشار ثبت‌شده را می‌خواند؛ اگر نسخه منتشرشده‌ای وجود نداشته باشد، Prompt فعلی Classpath حفظ می‌شود.
- UI مدیریت AI فقط ایجاد DRAFT را ارائه می‌کند و عملیات Stage/Publish جداگانه دارد.

## چرخه انتشار

`DRAFT → STAGING → PRODUCTION → ARCHIVED`

نسخه ARCHIVED می‌تواند برای Rollback دوباره به STAGING منتقل و پس از بررسی منتشر شود. تمام نسخه‌ها از زمان ایجاد از نظر محتوا immutable هستند؛ اصلاح متن با نسخه جدید.

## Migration

Migration جدید `V76__ai_prompt_version_integrity.sql`:
- ستون Hash و اطلاعات انتشار را اضافه می‌کند.
- Hash رکوردهای قدیمی را از محتوای موجود backfill می‌کند. سابقه انتشار ساختگی ایجاد نمی‌شود؛ نسخه‌های PRODUCTION قدیمی تا انتشار صریح جدید در مسیر Runtime مصرف نمی‌شوند.
- اگر برای یک Prompt بیش از یک نسخه PRODUCTION وجود داشته باشد، Migration عمداً fail می‌شود و وضعیت داده را خودکار حدس یا اصلاح نمی‌کند.
- Unique partial index و trigger محافظت از محتوا/چرخه عمر ایجاد می‌کند.

## مرزهای پذیرش

این تغییر فقط Prompt Registry را پیاده‌سازی می‌کند؛ به‌تنهایی موارد زیر را تکمیل نمی‌کند:
- اتصال امن و Production-ready بین `AiCapabilityPort` و `AiGateway`.
- جایگزینی مستقیم فراخوانی `AiGateway` در `PersianAgent`.
- Capability Routing و ACL سطح Case/Workspace برای همه مصرف‌کنندگان.
- Hard cancellation و بودجه واقعی تمام Attemptهای Provider/Fallback.
- پذیرش Runtime، تست PostgreSQL واقعی موقت و ۲۴ سناریوی Business E2E.

تا زمان تکمیل و پذیرش Bridge امن، Capabilityهای جدید همچنان Disabled باقی می‌مانند.

## آزمون‌ها

تست‌های جدید `AiPromptRegistryServiceTest` موارد زیر را پوشش می‌دهند:
- SHA-256 دقیق UTF-8.
- رد Hash نامعتبر/ناسازگار.
- رد عملیات مدیریت بدون `AI_MANAGE` پیش از هر دسترسی دیتابیس.
- رد `ROLE_TESTER` حتی در صورت وجود Authority مدیریت AI.

تست‌های Maven و Migration باید روی Clone محلی و PostgreSQL موقت اجرا شوند. این بسته نتیجه اجرای محلی Maven یا Migration را ادعا نمی‌کند.
