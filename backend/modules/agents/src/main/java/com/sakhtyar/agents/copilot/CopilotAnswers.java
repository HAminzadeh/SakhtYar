package com.sakhtyar.agents.copilot;

import static com.sakhtyar.agents.copilot.CopilotContract.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/** Deterministic answer composition. Only reviewed AI-05 projections, no model-generated facts. */
public final class CopilotAnswers {
    private CopilotAnswers() {}
    private record Label(String text, String unit) {}
    private static final Map<String,Label> LABELS = Map.ofEntries(
        Map.entry("status",new Label("وضعیت","")), Map.entry("landAreaM2",new Label("مساحت زمین","m²")),
        Map.entry("frontageM",new Label("بر ملک","m")), Map.entry("passageWidthM",new Label("عرض گذر","m")),
        Map.entry("buildingAreaM2",new Label("زیربنای موجود","m²")), Map.entry("existingFloors",new Label("طبقات موجود","طبقه")),
        Map.entry("existingUnits",new Label("واحدهای موجود","واحد")), Map.entry("constructionYear",new Label("سال ساخت ثبت‌شده","")),
        Map.entry("totalBuiltAreaM2",new Label("زیربنای کل","m²")), Map.entry("scenarioCost",new Label("هزینه سناریو","CURRENCY")),
        Map.entry("costPerBuiltM2",new Label("هزینه هر متر زیربنا","CURRENCY_M2")), Map.entry("proposedFloors",new Label("طبقات پیشنهادی","طبقه")),
        Map.entry("grossRevenue",new Label("درآمد برآوردشده","CURRENCY")), Map.entry("totalProjectCost",new Label("هزینه کل پروژه","CURRENCY")),
        Map.entry("projectedProfit",new Label("سود برآوردشده","CURRENCY")), Map.entry("roiPercent",new Label("بازده ثبت‌شده","%")),
        Map.entry("profitMarginPercent",new Label("حاشیه سود ثبت‌شده","%")), Map.entry("allowedResidentialFloors",new Label("طبقات مسکونی مستند","طبقه")),
        Map.entry("coverageRatio",new Label("نسبت سطح اشغال","نسبت")), Map.entry("verifiedRuleCount",new Label("تعداد قواعد تأییدشده","عدد")),
        Map.entry("conflictCount",new Label("تعداد تعارض‌ها","عدد")), Map.entry("reviewRequired",new Label("نیاز به بازبینی","")),
        Map.entry("presentClauseCount",new Label("بندهای شناسایی‌شده","عدد")), Map.entry("missingClauseCount",new Label("بندهای نیازمند بررسی","عدد")));
    private static final List<String> PROPERTY_INPUTS=List.of("landAreaM2","frontageM","passageWidthM");
    public static Answer unavailable(String text) { return new Answer(Status.UNAVAILABLE,text,List.of(),List.of(),List.of(),List.of(),List.of(),null); }
    public static Answer general(Topic topic, Set<String> permissions) {
        if(topic==Topic.KNOWLEDGE) return new Answer(Status.NO_SOURCE,"دسترسی عمومی به دانش منتشرشده هنوز در سیاست فعلی تأیید نشده است. پاسخ تخصصی بدون منبع ارائه نمی‌شود.",List.of(),List.of(),List.of(),List.of(new Link("راهنمای سامانه","/help")),List.of(),null);
        var links=new ArrayList<Link>(); links.add(new Link("راهنما و آموزش","/help"));
        if(permissions.contains("CASE_READ")){links.add(new Link("انتخاب پرونده","/cases"));links.add(new Link("تحلیل بازار","/market"));}
        if(topic==Topic.MARKET) return new Answer(Status.UNAVAILABLE,"جست‌وجوی مستقیم فرصت یا سازنده از دستیار فعال نیست. از صفحه مجاز بازار استفاده کنید.",List.of(),List.of(),List.of(),links,List.of(),null);
        return new Answer(Status.READY,"برای درخواست مشارکت در ساخت، ابتدا پرونده مجاز را انتخاب کنید؛ اطلاعات ملک، مدارک، ضوابط، هزینه ساخت و تحلیل مالی را تکمیل و با کارشناس بررسی کنید. این راهنما محاسبه یا پیشنهاد حقوقی قطعی نیست.",List.of(),List.of(),List.of(),links,List.of("پاسخ راهنمای ثابت سامانه است؛ مدل زبانی فراخوانی نشده است."),null);
    }
    public static Answer admin(Topic topic, boolean enabled, boolean registered, Set<String> permissions, UUID correlation) {
        var links=new ArrayList<Link>(); if(permissions.contains("OPERATIONS_READ"))links.add(new Link("مرکز عملیات","/admin/operations"));
        if(permissions.contains("AI_MANAGE"))links.add(new Link("مدیریت هوش مصنوعی","/admin/ai"));
        if(permissions.contains("USER_MANAGE"))links.add(new Link("تنظیمات پلتفرم","/admin/config"));
        var runtime=java.lang.management.ManagementFactory.getRuntimeMXBean();
        var heap=java.lang.management.ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        var facts=List.of(new Fact("aiEnabled","فعال بودن پیکربندی AI",enabled?"بله":"خیر",""),new Fact("providerRegistered","Provider فعال ثبت‌شده",registered?"بله":"خیر",""),new Fact("uptime","زمان کارکرد JVM",Long.toString(runtime.getUptime()/1000),"s"),new Fact("heapUsed","حافظه مصرفی Heap",Long.toString(heap.getUsed()),"B"));
        return new Answer(Status.READY, topic==Topic.CONFIG?"پیشنهاد: ابتدا تنظیمات و سازگاری Provider را در صفحه مجاز بررسی کنید. هیچ تنظیمی اعمال نشده است.":"وضعیت پیکربندی مدل از رجیستری داخلی خوانده شد؛ این نتیجه آزمون اتصال یا سلامت عملیاتی نیست.",
            facts,List.of(new Evidence("AiModelRegistry / JVM ManagementFactory",VERSION,correlation,Instant.now().toString(),"پیکربندی و شاخص‌های واقعی فرایند محلی؛ بدون آزمون اتصال سرویس‌ها")),List.of(),links,List.of("هیچ Probe شبکه یا مدل اجرا نشده است."),topic==Topic.CONFIG?new Draft("بررسی تنظیمات در صفحه مجاز",List.of(),false):null);
    }
    public static Answer fromTool(Topic topic, String status, Map<String,Object> values, List<String> missing,
                                  String source, String version, UUID correlation) {
        Objects.requireNonNull(values); Objects.requireNonNull(missing);
        if(!Set.of("SUCCESS","PARTIAL","NEEDS_INPUT").contains(status)) return unavailable("خواندن اطلاعات مجاز پرونده موفق نبود؛ داده‌ای حدس زده نشده است.");
        var facts=new ArrayList<Fact>(); var absent=new TreeSet<String>(missing);
        String currency=values.get("currencyCode") instanceof String c && c.matches("[A-Z]{3,8}")?c:null;
        for(var e:new TreeMap<>(values).entrySet()){
            Label l=LABELS.get(e.getKey()); if(l==null)continue; String val=safeValue(e.getValue()); if(val==null){absent.add(e.getKey());continue;}
            String unit=l.unit(); if(unit.startsWith("CURRENCY")){if(currency==null){absent.add("currencyCode");continue;}unit=currency+(unit.endsWith("_M2")?"/m²":"");}
            facts.add(new Fact(e.getKey(),l.text(),val,unit));
        }
        if(topic==Topic.SUMMARY&&facts.stream().noneMatch(f->f.key().equals("landAreaM2")))absent.add("landAreaM2");
        if(topic==Topic.PROPERTY)for(String key:PROPERTY_INPUTS)if(facts.stream().noneMatch(f->f.key().equals(key)))absent.add(key);
        var missingFields=absent.stream().map(k->LABELS.containsKey(k)?LABELS.get(k).text():k).toList();
        Status s=facts.isEmpty()?Status.NEEDS_INPUT:(!absent.isEmpty()||!status.equals("SUCCESS")?Status.PARTIAL:Status.READY);
        var provenance=new ArrayList<String>();
        for(String key:List.of("caseId","propertyId","assessmentId","financialAnalysisId","contractId"))if(values.get(key) instanceof UUID id)provenance.add(key+": "+id);
        for(String key:List.of("updatedAt","assessedAt","calculatedAt","checkedAt"))if(values.get(key) instanceof Instant at)provenance.add(key+": "+at);
        if(values.get("algorithmVersion") instanceof String ver && ver.matches("[A-Za-z0-9_.-]{1,64}"))provenance.add("algorithmVersion: "+ver);
        var evidence=facts.isEmpty()?List.<Evidence>of():List.of(new Evidence(source,version,correlation,Instant.now().toString(),"خروجی اعتبارسنجی‌شده سرویس؛ نه نقل‌قول سند. "+String.join(" | ",provenance)));
        var draft=topic==Topic.PROPERTY&&!missingFields.isEmpty()?new Draft("تکمیل دستی فیلدهای ناموجود در فرم ملک؛ مقدار جدید پیشنهاد نشده است",missingFields,false):null;
        return new Answer(s,facts.isEmpty()?"اطلاعات ثبت‌شده کافی نیست. ابتدا ورودی‌های پرونده را تکمیل کنید.":"مقادیر زیر از آخرین داده‌های ثبت‌شده و مجاز پرونده خوانده شده‌اند؛ محاسبه یا تأیید جدید انجام نشده است.",facts,evidence,missingFields,List.of(),List.of("مقادیر مالی برآورد هستند؛ ضوابط و قرارداد نیازمند بررسی انسانی‌اند.","زمان مشاهده با زمان اعتبار سند یکسان نیست."),draft);
    }
    private static String safeValue(Object x){
        if(x instanceof BigDecimal d && d.precision()<=40 && Math.abs((long)d.scale())<=18)return d.toPlainString();
        if(x instanceof Boolean b)return b?"بله":"خیر";
        if(x instanceof String s && s.matches("[A-Z][A-Z0-9_]{0,63}"))return s;
        return null;
    }
}
