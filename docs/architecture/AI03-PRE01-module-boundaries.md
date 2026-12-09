# PRE-006/007 — ماتریس مرز ماژول‌ها و گراف وابستگی

HEAD: `b35a3b18aeb36cf0d043f689f81b2fb437a15834`. مسئولیت‌های زیر تصمیم معماری پیشنهادی برای این بسته‌اند؛ وجود یک نقش یا API جدید از آنها استنباط نشود.

۳۸ فرزند ثبت‌شده (۳۷ ماژول و app)، parent جدا؛ POM همه فرزندان از GitHub خوانده شده. تعداد فایل‌ها شمار درخت Git است نه تعداد کلاس فعال. برای app شمار محلی گزارش می‌شود. هیچ مسیر LLM جدید فعال نیست؛ default deny برای همه ماژول‌ها. در وضع فعلی agents Gateway داخلی و ai-runtime آداپتور موجود را دارند.

| ماژول | مالکیت / مسئولیت | قرارداد / داده | مرز و هم‌پوشانی | مجوز AI در این بسته | وابستگی مستقیم داخلی در HEAD |
|---|---|---|---|---|---|
| agent-contracts | قرارداد XML/XSD و Port مستقل | Envelope، شناسه و ارجاع؛ بدون DB/SDK | قراردادهای نسخه‌دار؛ shared-kernel legacy حفظ شود | DENY (مسیر جدید) | — |
| agents | AgentBus و Registry و Agentهای موجود | AgentRequest/AgentResult؛ Gateway قدیمی فعلاً در همین ماژول | تفسیر و ارکستریشن؛ محاسبه بیزینسی در Domain Services | فقط مسیر موجود؛ بدون مجوز جدید | ai-runtime, shared-kernel, audit, casefile, property, knowledge, regulation, globalization, builder, contract, finance, analysis, market-intelligence |
| ai-capabilities | پیاده‌سازی زیرساختی سرویس مشترک AI | Port مستقل؛ حالت deny-all در این بسته | بدون رجیستری موازی Provider؛ wiring آینده فقط app | DENY (مسیر جدید) | — |
| ai-runtime | آداپتور فنی مدل | ChatPort/ChatInput/ChatResult و transport | SDK و transport؛ نه تصمیم بیزینسی | فقط مسیر موجود؛ بدون مجوز جدید | — |
| analysis | تحلیل و امکان‌سنجی موجود | FeasibilityService و نتایج تحلیل | مالک فعلی feasibility؛ هیچ انتقال سرویسی | DENY (مسیر جدید) | shared-kernel, audit, casefile, property, scenario, regulation |
| assembly | ترکیب مصالح و اجزا | قراردادهای موجود assembly | استفاده از material؛ بدون AI مستقیم | DENY (مسیر جدید) | shared-kernel, audit, material |
| audit | ثبت وقایع ممیزی | AuditService؛ شناسه و metadata مجاز | حفظ ثبت موجود؛ بدون prompt/raw XML | DENY (مسیر جدید) | — |
| automation | زیرساخت اتوماسیون | قراردادهای موجود automation | اجرای عملیات فقط policy/approval موجود | DENY (مسیر جدید) | — |
| builder | اطلاعات و تطبیق سازندگان | BuilderMatchingService و DTOهای موجود | مرجع تطبیق قطعی؛ Agent محاسبه موازی نکند | DENY (مسیر جدید) | shared-kernel, audit, casefile, property, contract |
| casefile | پرونده و مجوز دسترسی | CaseAccessService و شناسه پرونده | مرجع ACL و مالکیت؛ نه Header ادعایی | DENY (مسیر جدید) | shared-kernel, audit |
| config | پیکربندی برنامه | تنظیمات معتبر سرور | Secret/reference و profile؛ بدون XML آزاد | DENY (مسیر جدید) | — |
| contract | ساختار قرارداد حقوقی | سرویس و DTO قرارداد موجود | پیشنهاد مدل تأیید حقوقی نیست | DENY (مسیر جدید) | shared-kernel, audit, casefile |
| crawler | جمع‌آوری منابع | داده ورودی با منشأ | عدم write/publish خودکار از مدل؛ کنترل شبکه مستقل | DENY (مسیر جدید) | shared-kernel, audit, knowledge, globalization |
| document | سند و فایل | رفرنس سند و metadata | بدون ارسال فایل یا PII به مدل بدون policy | DENY (مسیر جدید) | shared-kernel, audit, casefile |
| feasibility | مرز آینده امکان‌سنجی | فقط اسکلت و نمونه قرارداد غیرفعال | FeasibilityService واقعی در analysis | DENY (مسیر جدید) | — |
| finance | محاسبات قطعی مالی | سرویس و DTO مالی موجود | BigDecimal و ارز صریح؛ مدل فقط توضیح | DENY (مسیر جدید) | shared-kernel, audit, casefile, analysis, owner, builder |
| geo | جغرافیا و مکان | DTO و سرویس مکان موجود | مختصات داده مجاز؛ بدون LLM مستقیم | DENY (مسیر جدید) | shared-kernel |
| globalization | محلی‌سازی و قواعد زبان/تقویم | locale، واحد و قالب موجود | عدم اختلاط تاریخ UI با machine UTC | DENY (مسیر جدید) | shared-kernel, audit, identity, casefile |
| identity | هویت و نقش | principal معتبر و سرویس هویت | اعتبارسنجی مستقل از XML | DENY (مسیر جدید) | shared-kernel, audit |
| integration-neshan | آداپتور نقشه | API/provider فنی موجود | egress جدا؛ هرگز از TEST بدون مجوز | DENY (مسیر جدید) | geo |
| intelligence | WorkflowExecutor موجود | تعاریف و وضعیت workflow | بدون موتور workflow موازی | DENY (مسیر جدید) | — |
| knowledge | دانش و مستندات تأییدشده | source/version/evidence refs | import/admin مسیرهای حساس؛ ممیزی تکمیلی | DENY (مسیر جدید) | shared-kernel, audit, document |
| market-intelligence | داده بازار | مشاهده و مقایسه بازار | قیمت مشاهده‌شده با زمان/منبع؛ بدون حدس | DENY (مسیر جدید) | shared-kernel, audit |
| material | مصالح و ویژگی‌ها | DTO و قواعد مصالح موجود | پذیرش اعداد از منبع معتبر | DENY (مسیر جدید) | shared-kernel, audit, knowledge |
| monitoring | پایش و سلامت | metrics و metadata | عدم ثبت prompt/raw response/PII | DENY (مسیر جدید) | audit, market-intelligence, notification |
| notification | اعلان | رویداد و recipient مجاز | عدم ارسال خودکار بر اساس پیشنهاد مدل | DENY (مسیر جدید) | audit |
| owner | اطلاعات مالکین | DTO مالک و پرونده مجاز | PII و ACL؛ نگهداری در دامنه | DENY (مسیر جدید) | shared-kernel, audit, property |
| persian-intelligence | قابلیت‌های زبانی موجود | نرمال‌سازی/زبان فارسی | هماهنگ با PersianAgent؛ بدون LLM موازی | DENY (مسیر جدید) | — |
| property | ملک و مشخصات | PropertyService/DTO موجود | داده ثبت‌شده خودکار VERIFIED نیست | DENY (مسیر جدید) | shared-kernel, audit, casefile |
| quality | کنترل کیفیت و TEST workspace | SimulationWorkspaceAuthorizationService | مرجع تفکیک و پذیرش؛ نه mock production | DENY (مسیر جدید) | identity |
| regulation | ضوابط و شواهد شهرسازی | RegulationEvidenceService و منابع | حفظ منطق و داده واقعی؛ تأیید کارشناس | DENY (مسیر جدید) | shared-kernel, audit, property, casefile, knowledge, globalization, scenario |
| risk | مرز آینده ریسک | فقط اسکلت | عدم اختراع موتور ریسک | DENY (مسیر جدید) | — |
| scenario | سناریوهای ساخت | سرویس سناریو | حفظ محاسبات و schema موجود | DENY (مسیر جدید) | shared-kernel, audit, assembly |
| sensitivity | تحلیل حساسیت | سرویس حساسیت و ورودی مالی | محاسبات قطعی؛ عدم جایگزینی مدل | DENY (مسیر جدید) | shared-kernel, audit, casefile, finance |
| shared-kernel | انواع و قراردادهای مشترک legacy | CanonicalAgentRequest/Response و XmlContractValidator | حفظ compatibility؛ قرارداد جدید در agent-contracts | DENY (مسیر جدید) | — |
| urban-planning | مرز آینده شهرسازی | فقط اسکلت | regulation/geo مالک خدمات فعلی | DENY (مسیر جدید) | — |
| web-bff | مرز UI/API تجمیعی | REST/JSON موجود | عدم الزام XML در UI | DENY (مسیر جدید) | casefile, property, regulation, analysis, finance, sensitivity, builder, contract, market-intelligence |
| app | Composition root | ترکیب Beanها و profileها | wiring آینده پس از ACL/test؛ اکنون بدون تغییر | DENY (مسیر جدید) | shared-kernel, audit, identity, globalization, casefile, property, owner, document, geo, integration-neshan, agents, builder, contract, persian-intelligence, knowledge, crawler, material, assembly, scenario, regulation, finance, sensitivity, analysis, intelligence, market-intelligence, notification, monitoring, web-bff, quality, config, automation |

## گراف
یال‌های داخلی declared در HEAD: 126؛ در Candidate: 127. گراف direct و transitive و SHA تمام POMها در `ai03-pre01-module-graph.json`. چرخه در گراف declared محاسبه‌شده وجود ندارد.

تغییر تنها یال جدید: `ai-capabilities → agent-contracts`. `agents → ai-runtime` و `agents → finance/property/analysis` برقرار می‌ماند. `finance → agents` و `domain → ai-capabilities implementation` ممنوع. app به دو ماژول تازه وابسته نشده چون هیچ مسیر جدید فعال نیست. Effective Maven graph و dependency tree در Gate محلی، و نبود duplicate bean در پذیرش runtime جداگانه بررسی می‌شود.
