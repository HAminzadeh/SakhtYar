# کاتالوگ معماری AI-03 در HEAD مبنا

HEAD: `c0708cdd5e949efaaf5192c30af0edab7985d55f` — branch `v2`.

## نمای کلی

ساخت‌یار در این نسخه یک Modular Monolith با Maven reactor شامل 38 child project است: 37 ماژول زیر `backend/modules` و یک `app` به‌عنوان Composition Root. Parent POM جداست. گراف مستقیم داخلی POMها 128 edge دارد؛ گراف اعلام‌شده در فایل `AI03-PRE05-module-graph.json` ذخیره شده است. این گراف هنوز جایگزین `mvn dependency:tree` مؤثر نیست.

| ماژول | مالکیت فعلی در سورس/مستندات | مرز مهم |
|---|---|---|
| `agent-contracts` | XML/XSD، QName/version/direction و `AiCapabilityPort` مستقل | بدون Spring، DB، SDK یا provider |
| `agents` | AgentBus، Registry، ده Agent موجود و Gateway legacy | تنها مسیر legacy؛ توسعه جدید نباید direct LLM call اضافه کند |
| `ai-capabilities` | قرارداد/fixture و DisabledCapabilityPort | runtime جدید و production wiring غیرفعال |
| `ai-runtime` | Adapter فنی و SDKهای مدل | تنها محل مجاز وابستگی مستقیم LangChain4j |
| `analysis` | تحلیل و `FeasibilityService` واقعی | مالک فعلی امکان‌سنجی |
| `feasibility` | مرز/اسکلت آینده | سرویس موجود از analysis منتقل نشده |
| `risk` | مرز/اسکلت آینده | موتور ریسک جدید ادعا نمی‌شود |
| `urban-planning` | مرز/اسکلت آینده | مالک خدمات جاری در regulation/geo باقی است |
| `shared-kernel` | قراردادها و انواع legacy مشترک | compatibility حفظ شود؛ قرارداد جدید در agent-contracts |
| `audit` | AuditService و sanitizer | prompt/raw XML/PII نباید وارد audit شود |
| `identity` | هویت، principal و نقش‌ها | مرجع هویت معتبر سرور |
| `casefile` | پرونده، دسترسی و ownership | مرجع ACL پرونده |
| `property` | ملک و مشخصات | داده ثبت‌شده خودکار VERIFIED نیست |
| `owner` | مالکین و داده شخصی | ACL و PII در دامنه باقی می‌ماند |
| `document` | سند و فایل | مرجع سند و metadata |
| `geo` | جغرافیا و مکان | قرارداد Provider در Domain |
| `integration-neshan` | Adapter نقشه Neshan | egress فقط در policy مربوط |
| `globalization` | locale، زبان، تقویم و قالب | تاریخ machine و نمایش UI جدا |
| `persian-intelligence` | قابلیت‌های زبان فارسی موجود | از ایجاد normalizer موازی خودداری شود |
| `knowledge` | دانش، منبع و evidence | مسیرهای admin/import نیازمند ممیزی ACL |
| `crawler` | جمع‌آوری منابع | provenance و کنترل شبکه |
| `regulation` | ضوابط و شواهد شهرسازی | منبع و تأیید کارشناس لازم |
| `market-intelligence` | داده بازار و مقایسه | قیمت مشاهده‌شده با زمان/منبع |
| `finance` | محاسبات مالی قطعی | BigDecimal و ارز صریح |
| `sensitivity` | تحلیل حساسیت | محاسبات قطعی |
| `builder` | اطلاعات و تطبیق سازندگان | مرجع تطبیق قطعی |
| `contract` | ساختار قرارداد | پیشنهاد مدل تأیید حقوقی نیست |
| `material` | مصالح و ویژگی‌ها | داده و واحد با منبع |
| `assembly` | ترکیب مصالح و اجزا | استفاده از material |
| `scenario` | سناریوهای ساخت | موتور سناریو موجود |
| `monitoring` | پایش دامنه‌ای موجود | مستقل از AgentMeters |
| `notification` | اعلان | اقدام حساس نیازمند policy |
| `web-bff` | REST/BFF برای UI | REST/JSON حفظ؛ XML الزام UI نیست |
| `quality` | TEST workspace و پذیرش سناریو | مرز TEST، نه mock production |
| `config` | پیکربندی معتبر سرور | secrets فقط از server reference |
| `automation` | زیرساخت اتوماسیون | اجرای عملیات با policy/approval |
| `intelligence` | WorkflowExecutor موجود | موتور موازی ساخته نشود |
| `app` | Composition Root و wiring | تنها محل composition؛ dependency معکوس دامنه ممنوع |

## Agentهای واقعی

فقط این ده کلاس در `agents` به‌عنوان Agent موجود شناسایی شدند:

1. `PersianAgent`
2. `PropertyAgent`
3. `MunicipalityAgent`
4. `ValuationAgent`
5. `ConstructionAgent`
6. `FinancialAgent`
7. `LegalAgent`
8. `ContractAgent`
9. `MatchingAgent`
10. `ResearchAgent`

کاتالوگ نقش شامل 45 ورودی است: 10 نقش موجود و 35 نقش بالقوه که کلاس یا grant اجرایی محسوب نمی‌شوند.

## Capability catalog

کاتالوگ PRE-02 شامل 60 ورودی است:
- 8 مورد `DISABLED_FIXTURE_ONLY`؛ قراردادهای مصنوعی برای آزمون، نه قابلیت AI عملیاتی.
- 52 مورد `DISABLED_NOT_IMPLEMENTED`.
- هیچ `allowedRuntimeCallers` در catalog ثبت نشده است.
- فعال‌سازی runtime، Provider، prompt registry، bridge یا domain consumer در PRE-05 انجام نمی‌شود.

## قرارداد XML

`ContractSchemas` چهل تعریف QName/version/direction دارد. شش XSD در کل backend موجود است (پنج مورد در `agent-contracts` و یک مورد در `shared-kernel`) و چهل fixture XML مصنوعی در مسیر PRE-01 ثبت شده‌اند. `XSD validity` به‌تنهایی semantic validity، ACL، provenance یا approval نیست.

## وابستگی و مسیر LLM

- گراف POM در `AI03-PRE05-module-graph.json` بر اساس SHAهای واقعی POM در HEAD مبنا ثبت شده است.
- `agents` به `ai-runtime` و `agent-contracts` وابسته است و همچنان Gateway legacy را در خود دارد.
- `ai-runtime` محل SDKهای فنی است؛ POM والد LangChain4j BOM را روی `1.24.1` pin کرده و سه SDK فنی Ollama/OpenAI/Anthropic در POM همین ماژول آمده‌اند.
- `app` Composition Root است.
- Domainها نباید به `agents` یا implementation ماژول `ai-capabilities` وابسته شوند.
- scan واژگانی source فقط candidate reference می‌دهد؛ call graph، bytecode reachability، Spring runtime interception یا firewall proof نیست.

## دیتابیس و E2E

- Migrationهای فعلی V1..V75 هستند؛ CI همه را روی PostgreSQL موقت اعمال کرده است.
- PRE-05 هیچ migration یا schema change دیتابیس ندارد.
- کاتالوگ E2E شامل 24 سناریو است: 23 مورد `NOT_IMPLEMENTED_FULL_E2E` و E2E-14 با وضعیت `LIMITED_CORE_FIXTURE`. هیچ سناریویی با این کاتالوگ به‌تنهایی FULL_BUSINESS_E2E پذیرفته نمی‌شود.
