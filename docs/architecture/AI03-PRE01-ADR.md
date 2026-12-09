# ADR AI-03-PRE-01 — مرز قرارداد و سرویس مشترک AI

- وضعیت: Candidate؛ بدون فعال‌سازی تولید
- مبنا: `b35a3b18aeb36cf0d043f689f81b2fb437a15834`
- تصمیم: Modular monolith موجود حفظ شود. XML 1.0 UTF-8 / XSD 1.0 فقط در مرز Agent و capability؛ REST/JSON و فراخوانی داخلی Domain Services موجود ثابت. JSON مدل پیشنهاد غیرقابل‌اعتماد است؛ Java typed DTO و BigDecimal مرجع معنا/محاسبه.

## گزینه‌ها و دلیل انتخاب

| گزینه | تصمیم و دلیل |
|---|---|
| تبدیل همه APIها و سرویس‌های داخلی به XML | رد؛ هزینه تغییر و regression و احتمال نشت scope؛ نیاز معماری نیست |
| Gateway دوم یا انتقال فوری Gateway | رد؛ Gateway در agents به دامنه‌ها وابسته است؛ خطر cycle و bypass |
| Port مستقل در agent-contracts و adapter در ai-capabilities | انتخاب؛ فقط نمونه deny-all اکنون، wiring در app پس از پذیرش PRE-02/03 |
| schema آزاد یا Map برای اطلاعات حساس | رد؛ قرارداد نوع‌دار و version دقیق، extension allowlist |
| Spring/SDK/DB در agent-contracts | رد؛ Java 21 JAXP داخلی؛ JUnit فقط scope test (مدیریت نسخه Parent Boot موجود) |

## نقشه compile-time و runtime

```mermaid
graph TD
  APP[app composition root] --> AG[agents existing]
  AG --> RT[ai-runtime]
  AG --> DOM[finance / property / analysis / other domains]
  CAP[ai-capabilities inactive] --> AC[agent-contracts]
```

**وضع موجود:** AgentController → PersianInputGateway → AgentOrchestrator/AgentBus → PersianAgent → AiGateway → AiModelRegistry → OllamaAiModelProvider/OllamaRuntimeBridge → LocalOllamaChatAdapter / legacy local transport. AiGateway admission/budget/routing/circuit/deadline موجود حفظ. AgentBus و WorkflowExecutor جابه‌جا نمی‌شوند. مسیرهای business به سرویس قطعی خود می‌روند. وجود Class/Port به معنی فعال بودن wiring نیست.

**هدف پس از PRE-02/03:** Consumer → AiCapabilityPort (contract only) → admission adapter (app composition) → AiGateway موجود → ai-runtime؛ XML validation و ACL و server context قبل از اجرا و پس از عملیات طولانی. هیچ وابستگی domain→agents/implementation و هیچ Bean lookup پنهان. تغییر فعلی app ندارد. برای Bridge واقعی ابتدا actual call sites، trusted context، بودجه و egress و regression را اثبات کن.

| مسیر مدیریتی موجود | سیاست هدف / وضعیت |
|---|---|
| Ai02RoutingPreviewController | read-only، بدون provider/health/secret؛ حفظ؛ تست موجود |
| AiPlaygroundController | مسیر مدیریتی موجود، AI_MANAGE/ROLE_TESTER بررسی کامل در PRE-02/03؛ مجوز جدید داده نمی‌شود |
| AiAdminController / OllamaProcessManager | health/lifecycle narrow؛ همه invocationها و destination باید ممیزی شوند؛ عدم فعال‌سازی جدید |
| KnowledgeAiImport/Lifecycle/Workspace/TextEdit/Curation/Catalogue | وجود مسیرها در tree احراز؛ call graph دقیق تا SDK/HTTP و ACL unresolved، بدون استثنای ضمنی |
| WorkflowExecutor / AgentBus | حفظ موتور موجود؛ typed adapter و context در PRE-03 |
| EmbeddingPort / RerankingPort / StreamingChatPort | وجود interface احراز؛ activation و callerها UNVERIFIED |
| ExternalChatAdapter | ExternalEgressAdmission موجود؛ cloud همچنان غیرفعال، no-cloud به‌تنهایی firewall نیست |
| Phase06FakeAiModelProvider | فقط صریح TEST wiring؛ نمونه جدید deny-all fake production نیست |

نقشه فوق بر بررسی فایل‌های مشخص متکی است؛ scan کامل call site با `scripts/testing/audit_ai03_pre01.py` در snapshot تولید می‌شود و اثبات runtime interception نیست. هیچ مدل یا DB واقعی در این بسته فراخوانی نمی‌شود.

## قرارداد، trust و نسخه

- URIهای ثابت `https://sakhtyar.ir/contracts/{family}/v1`؛ schemaId = QName + version + direction. نسخه `1.0` دقیق؛ unknown یا minor جدید تا adapter صریح رد. XML 1.0 UTF-8 بدون BOM، XSD 1.0؛ namespace URI آدرس بازیابی نیست. SchemaFactory فقط پنج resource محلی و resolver deny. No wildcard/lax، DTD/XXE/XInclude/xsi schema hints رد. Byte limit 65536، depth 32، attributes 24، elements 2048، text 8192. DOM فقط روی ورودی bounded و parser سخت‌گیری‌شده برای gate پایه؛ streaming codec، registry قابل توسعه و C14N در PRE-02، هنوز هیچ digest معنایی تعریف نشده.
- Header فقط declaration؛ `requireDeclaredMatch` تطبیق با metadata مستقل سرور است، نه ACL. TEST workspace/run لازم؛ REAL workspace/run ممنوع. case فقط برای مسیرهای مشخص Persian/Property در سطح schema اختیاری؛ مجوز no-case مستقل لازم. مدل نمی‌تواند caller/role/actor را اثبات کند. ApprovalReference یک شناسه/دامنه/version/hash/expiry است، نه credential؛ `requireApprovalAuthority` فعلاً همواره رد. EvidencePassport و Verification اعلامی نیازمند registry/ACL مستقل‌اند؛ مدل/کاربر/استخراج قواعد حق VERIFIED ندارند.
- مقادیر decimal حداکثر ۳۰ رقم/۱۰ رقم اعشار، Money currency صریح IRR/TOMAN/USD/EUR، IRR↔TOMAN فقط mapping مجاز با factor 10؛ تبدیل FX وجود ندارد. واحد M/M2 از نام field مشخص، coverageRatio بین 0 و1، درصد با نام Percent؛ FAR و completeness legacy تا تعیین دقیق scale blocked. تاریخ ISO Gregorian UTC؛ localization در UI موجود. confidence احتمال/امتیاز اعلامی است، نه اثبات صحت.
- JSON/XML و typed mapping کامل، precision round-trip و renderer، C14N رسمی، no-direct-LLM architecture enforcement، dedup scoped، workflow runtime و ۸ capability عملیاتی در PRE-02/03. کاتالوگ 45 نقش و 60 capability فقط metadata؛ همه قابلیت‌های جدید disabled.
- امنیت مالی: بودجه fail-closed موجود حفظ؛ V74 ledger و V75 history از HEAD قبلی هستند، هیچ migration در این بسته. reserve/reconcile در Gateway، چند scope، tokenizer دقیق، hard cancellation، dynamic factory/pool، egress authorization/network isolation و Business E2E هنوز open؛ مسیر ناقص فعال نشود.

## استاندارد منابع

- Oracle Java 21 JAXP security guide: https://docs.oracle.com/en/java/javase/21/security/java-api-xml-processing-jaxp-security-guide.html (FSP، external access restriction، processing limits).
- W3C XML Schema 1.0 Structures: https://www.w3.org/TR/xmlschema-1/ (namespace، schema composition، types).
- هیچ ارتقای Java/Spring/LangChain4j/Jackson یا dependency تولید خارجی انجام نشده.

## Rollback

این بسته فقط سورس/مستندات و دو POM تستی/زیرساختی را گسترش می‌دهد، نه DB یا runtime. Installer فقط delta ثبت‌شده را با hash و backup خارج repo بازگردانی می‌کند؛ app و سرویس بیزینسی تغییر ندارند. Rollback سورس پس از Commit نیازمند فرایند Git مصوب است؛ خودکار reset/clean ممنوع.
