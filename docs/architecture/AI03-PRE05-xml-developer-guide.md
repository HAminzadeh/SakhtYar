# راهنمای توسعه قرارداد XML ساخت‌یار — AI-03 PRE-05

**مبنای سورس:** `c0708cdd5e949efaaf5192c30af0edab7985d55f`  
**نسخه قرارداد ثبت‌شده:** `1.0`  
**Encoding:** UTF-8  
**XML:** 1.0  
**Schema language:** XSD 1.0

این راهنما بر اساس `ContractSchemas.java`، شش XSD موجود و 40 fixture ثبت‌شده نوشته شده است. اعتبار XSD به‌تنهایی مجوز، مالکیت پرونده، صحت منبع، تأیید انسانی یا صحت محاسبه را ثابت نمی‌کند.

## 1. Namespace و شناسه قرارداد

کلاس `com.sakhtyar.agentcontracts.ContractSchemas` مقدار پایه را چنین تعریف می‌کند:

`https://sakhtyar.ir/contracts/`

Namespace هر خانواده:
- Agent: `https://sakhtyar.ir/contracts/agent/v1`
- Capability: `https://sakhtyar.ir/contracts/capability/v1`
- Workflow: `https://sakhtyar.ir/contracts/workflow/v1`
- Feasibility preview: `https://sakhtyar.ir/contracts/feasibility-preview/v1`
- Common: `https://sakhtyar.ir/contracts/common/v1`

هویت هر پیام ترکیب QName، version و direction است. Direction از پسوند Request/Response در Registry تعیین می‌شود. کلید ناشناخته باید رد شود؛ fallback به schema یا version دیگر مجاز نیست.

## 2. Registry موجود

`ContractSchemas` چهل تعریف یکتا ثبت می‌کند:

| خانواده | ریشه‌های Request/Response | XSD |
|---|---|---|
| Agent (10 زوج) | Persian, Property, Municipality, Valuation, Construction, Financial, Legal, Contract, Matching, Research | `agent-v1.xsd` |
| Capability (8 زوج) | PersianExtraction, FinancialExplanation, IntentDetection, TextSummarization, TextClassification, QuestionGeneration, ResponseGeneration, InconsistencyDetection | `capability-v1.xsd` |
| Workflow (1 زوج) | WorkflowRequest / WorkflowResponse | `workflow-v1.xsd` |
| Feasibility preview (1 زوج) | FeasibilityPreviewRequest / FeasibilityPreviewResponse | `feasibility-preview-v1.xsd` |

همه ریشه‌ها و مسیر دقیق fixtureها در `AI03-PRE05-xml-inventory.json` آمده‌اند. فایل‌های fixture در `backend/modules/agent-contracts/src/test/resources/pre01/fixtures/` هستند. این fixtureها داده مصنوعی‌اند؛ capability fixtures مجوز اجرای واقعی ایجاد نمی‌کنند.

## 3. شش XSD موجود

پنج XSD در `agent-contracts`:
- `contracts/pre01/common-v1.xsd`
- `contracts/pre01/agent-v1.xsd`
- `contracts/pre01/capability-v1.xsd`
- `contracts/pre01/workflow-v1.xsd`
- `contracts/pre01/feasibility-preview-v1.xsd`

یک XSD legacy/مشترک در `shared-kernel`:
- `contracts/urban-query-v1.xsd`

`ContractSchemas.compileAll()` پنج XSD محلی `agent-contracts` را در یک مجموعه بسته compile می‌کند. قرارداد `urban-query-v1.xsd` از مسیر validator موجود `shared-kernel` بررسی می‌شود.

## 4. API parser و مراحل اعتبارسنجی

API ثبت‌شده:
- `ContractSchemas.descriptors()`
- `ContractSchemas.require(Key)`
- `ContractSchemas.compileAll()`
- `ContractSchemas.validate(byte[] xml, Key expected)`

`validate` یک `ValidatedEnvelope` شامل `Key` و `DeclaredHeader` برمی‌گرداند. `DeclaredHeader` شامل requestId، correlationId، caseId، conversationId، scope، locale، caller، causationId، workspaceId و runId است. این header فقط metadata اعلام‌شده است؛ principal، role، case ACL یا approval معتبر نیست.

ترتیب کنترل:
1. کلید قرارداد باید در Registry باشد.
2. XML باید non-empty و حداکثر 65,536 byte باشد.
3. UTF-8 معتبر، بدون BOM و XML version 1.0 لازم است.
4. parser امن با DTD و external entity غیرفعال اجرا می‌شود.
5. محدودیت ساختار اعمال می‌شود.
6. QName و version ریشه باید دقیقاً با expected key برابر باشد.
7. XSD محلی validate می‌شود.
8. semantic policy موجود روی envelope/header اعمال می‌شود.
9. authorization و ownership باید جداگانه از context معتبر سرور انجام شود.

## 5. محدودیت‌های parser و XXE

پیاده‌سازی فعلی:
- `FEATURE_SECURE_PROCESSING=true`
- `ACCESS_EXTERNAL_DTD=""`
- `ACCESS_EXTERNAL_SCHEMA=""`
- `disallow-doctype-decl=true`
- external general/parameter entities غیرفعال
- external DTD loading غیرفعال
- XInclude غیرفعال
- `EntityResolver` با رد external entity
- resolver شبکه/فایل برای schema وجود ندارد؛ فقط منابع classpath allowlisted
- `xsi:schemaLocation` و schema hint در ورودی رد می‌شود
- سقف عمق: رد در depth برابر 32
- سقف تعداد Element: 2048
- سقف attribute در هر عنصر: 24
- سقف طول مقدار هر attribute: 8192 کاراکتر
- سقف مجموع text در هر عنصر: 8192 کاراکتر
- سقف کلی XML: 65,536 byte

DTD، entity، XInclude، schema خارجی، processing instruction، namespace/version ناشناخته و ساختار خارج از حد باید fail closed شوند. برای تست XXE فقط fixture محلی و بی‌خطر بساز؛ هیچ فایل یا endpoint واقعی را هدف قرار نده.

## 6. عدد، واحد، ارز و منشأ

- مقادیر مالی و اعشاری در Java باید `BigDecimal` و رشته decimal دقیق باشند؛ از `double` برای مبلغ/مساحت/نسبت استفاده نکن.
- واحد و currency باید صریح باشند؛ اگر ارز یا واحد مشخص نیست، مقدار را به fact تأییدشده تبدیل نکن.
- داده اعلام‌شده کاربر `USER_STATED_UNVERIFIED` است؛ ذخیره شدن داده نیز به‌تنهایی `VERIFIED` نمی‌سازد.
- تعارض بین کاربر، سند و داده ذخیره‌شده باید حفظ و برای رفع تعارض متوقف شود؛ مدل حق انتخاب خودکار مقدار مرجع ندارد.
- مدل نمی‌تواند source stamp، approval، actor، role، scope یا status تأیید بسازد.

## 7. Human approval و authorization

هیچ QName یا XML field به‌تنهایی مجوز write، انتشار، تأیید حقوقی/مالی یا اجرای capability نیست. actor، case، scope، operation، version/hash، expiry و اختیار باید از سرویس معتبر سمت سرور و policy مستقل بررسی شوند. `DeclaredHeader.caller` یا `scope` هویت و مجوز محسوب نمی‌شوند. `approvalRef` ناشناخته یا user-controlled باید رد شود.

## 8. خطاهای ثابت شناخته‌شده در parser

نمونه reason codeهای موجود:
- `UNKNOWN_CONTRACT`
- `XML_SIZE`
- `XML_ENCODING`
- `XML_VERSION`
- `XML_DECLARATION`
- `XML_EXTERNAL_ENTITY`
- `EXTERNAL_SCHEMA_FORBIDDEN`
- `XML_XINCLUDE`
- `XML_SCHEMA_HINT_FORBIDDEN`
- `XML_STRUCTURE_LIMIT`
- `XML_ATTRIBUTE_LIMIT`
- `XML_TEXT_LIMIT`
- `XML_NODE_FORBIDDEN`
- `CONTRACT_IDENTITY_MISMATCH`
- `XML_CONTRACT_INVALID`
- `CONTRACT_SCHEMA_COMPILE_FAILED`

جزئیات parser exception، raw XML، prompt، PII و secret را در log یا telemetry مشترک ثبت نکن.

## 9. توسعه نسخه جدید و سازگاری عقب‌رو

1. ابتدا QName، مالک، direction، version و تغییر سازگاری را در ADR ثبت کن.
2. نسخه جدید را صریح اضافه کن؛ schema قبلی را بی‌صدا بازنویسی نکن.
3. schema فقط در classpath و allowlist باشد؛ resolver خارجی اضافه نکن.
4. برای هر Request/Response fixture مثبت، malformed، unknown version/namespace، decimal/unit، conflict و authorization-negative بساز.
5. registry باید دقیقاً یک descriptor برای هر key داشته باشد؛ duplicate باید build/test را fail کند.
6. parser structural، semantic، source/evidence و ACL را جدا نگه دار.
7. نمونه را با `compileAll`, codec tests و full Maven reactor validate کن.
8. تغییر API/REST/JSON را مستقل از XML compatibility بررسی کن؛ UI مجبور به ارسال XML نیست.

## 10. وضعیت فعال‌سازی

- Existing internal Property XML exchange در PRE-03 opt-in و محدود است.
- سایر Agent XML adapters و Workflow XML به‌صورت عمومی فعال نشده‌اند.
- Capability contracts در catalog/fixture هستند و production runtime disabled است.
- PRE-05 هیچ route، Spring bean، provider، migration یا capability جدیدی فعال نمی‌کند.

## 11. شواهد آزمون

در CI مبنای HEAD، full Maven `clean verify` موفق است. PRE-05 installer نیز همین قراردادها را در `git archive` snapshot بررسی می‌کند. این تست‌ها جایگزین live Spring filter-chain، runtime startup، RLS یا Business E2E نیستند.
