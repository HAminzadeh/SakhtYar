package com.sakhtyar.agents.provider;

import com.sakhtyar.agents.input.PersianInputNormalizer;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Strict allowlist and source-evidence checks for Persian Agent model output.
 * The model may extract explicit facts; it may not invent or calculate them.
 */
public final class PersianAiParameterPolicy {

    public static final Set<String> NUMERIC = Set.of(
            "landAreaM2", "frontageM", "passageWidthM", "buildingAreaM2",
            "constructionYear", "existingFloors", "existingUnits", "parkingSpaces",
            "basementFloors", "coverageRatio", "allowedResidentialFloors", "commonAreaRatio",
            "landPricePerM2", "landValue", "constructionCostPerM2", "salePricePerM2",
            "ownerSharePercent", "permitCost", "demolitionCost", "insuranceCost",
            "engineeringCost", "financingCost", "otherCosts", "grossConstructionAreaM2",
            "saleableAreaM2"
    );

    public static final Set<String> TEXT = Set.of(
            "location", "province", "city", "district", "neighborhood", "address",
            "orientation", "propertyType", "buildingCondition", "cornerPosition",
            "zoneCode", "landUse", "currencyUnit"
    );

    public static final Set<String> BOOLEAN = Set.of(
            "hasElevator", "hasParking", "hasBasement", "isCorner", "isVacantLand"
    );

    public static final Set<String> ORIENTATIONS = Set.of(
            "NORTH", "SOUTH", "EAST", "WEST",
            "NORTH_EAST", "NORTH_WEST", "SOUTH_EAST", "SOUTH_WEST"
    );

    public static final Set<String> ALL = buildAll();

    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final BigDecimal MAX_DIMENSION = new BigDecimal("10000000");
    private static final BigDecimal MAX_MONEY = new BigDecimal("1000000000000000000");
    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");

    private static final Set<String> PERCENTAGES =
            Set.of("coverageRatio", "commonAreaRatio", "ownerSharePercent");
    private static final Set<String> DIMENSIONS =
            Set.of("landAreaM2", "frontageM", "passageWidthM", "buildingAreaM2",
                    "grossConstructionAreaM2", "saleableAreaM2");
    private static final Set<String> COUNTS =
            Set.of("existingFloors", "existingUnits", "parkingSpaces",
                    "basementFloors", "allowedResidentialFloors");
    private static final Set<String> MONEY =
            Set.of("landPricePerM2", "landValue", "constructionCostPerM2",
                    "salePricePerM2", "permitCost", "demolitionCost",
                    "insuranceCost", "engineeringCost", "financingCost", "otherCosts");

    private static final Map<String, List<String>> NUMERIC_CUES = Map.ofEntries(
            Map.entry("landAreaM2", List.of("زمین", "مساحت", "متراژ", "متر")),
            Map.entry("frontageM", List.of("بر", "عرض")),
            Map.entry("passageWidthM", List.of("گذر", "معبر")),
            Map.entry("buildingAreaM2", List.of("زیربنا", "ساختمان", "متر مربع")),
            Map.entry("constructionYear", List.of("سال ساخت", "ساخت سال", "مال سال", "برای سال")),
            Map.entry("existingFloors", List.of("طبقه")),
            Map.entry("existingUnits", List.of("واحد")),
            Map.entry("parkingSpaces", List.of("پارکینگ")),
            Map.entry("basementFloors", List.of("زیرزمین")),
            Map.entry("coverageRatio", List.of("سطح اشغال")),
            Map.entry("allowedResidentialFloors", List.of("طبقه مجاز", "مجاز", "تراکم")),
            Map.entry("commonAreaRatio", List.of("مشاعات")),
            Map.entry("landPricePerM2", List.of("قیمت زمین", "قیمت هر متر")),
            Map.entry("landValue", List.of("ارزش زمین", "ارزش ملک")),
            Map.entry("constructionCostPerM2", List.of("هزینه ساخت", "هزینه هر متر")),
            Map.entry("salePricePerM2", List.of("قیمت فروش", "فروش متری")),
            Map.entry("ownerSharePercent", List.of("سهم مالک", "سهم")),
            Map.entry("permitCost", List.of("پروانه", "عوارض")),
            Map.entry("demolitionCost", List.of("تخریب")),
            Map.entry("insuranceCost", List.of("بیمه")),
            Map.entry("engineeringCost", List.of("مهندسی", "نظام مهندسی")),
            Map.entry("financingCost", List.of("تامین مالی", "تأمین مالی", "تسهیلات")),
            Map.entry("otherCosts", List.of("سایر هزینه", "هزینه دیگر")),
            Map.entry("grossConstructionAreaM2", List.of("زیربنا", "مساحت کل")),
            Map.entry("saleableAreaM2", List.of("قابل فروش", "مساحت فروش", "زیربنای مفید"))
    );

    private static final Map<String, String> ENUM_TERMS = Map.ofEntries(
            Map.entry("RESIDENTIAL", "مسکونی"),
            Map.entry("COMMERCIAL", "تجاری"),
            Map.entry("OFFICE", "اداری"),
            Map.entry("MIXED_USE", "مختلط"),
            Map.entry("NEW", "نوساز"),
            Map.entry("OLD", "قدیمی"),
            Map.entry("NEEDS_REBUILD", "کلنگی"),
            Map.entry("CORNER", "نبش"),
            Map.entry("MIDDLE", "میانی"),
            Map.entry("NORTH", "شمالی"),
            Map.entry("SOUTH", "جنوبی"),
            Map.entry("EAST", "شرقی"),
            Map.entry("WEST", "غربی"),
            Map.entry("NORTH_EAST", "شمال شرقی"),
            Map.entry("NORTH_WEST", "شمال غربی"),
            Map.entry("SOUTH_EAST", "جنوب شرقی"),
            Map.entry("SOUTH_WEST", "جنوب غربی")
    );

    private PersianAiParameterPolicy() {
    }

    public static Map<String, Object> safeContext(Map<String, Object> input) {
        if (input == null || input.isEmpty()) {
            return Map.of();
        }
        LinkedHashMap<String, Object> safe = new LinkedHashMap<>();
        input.forEach((key, value) -> {
            if (safe.size() >= 64 || key == null || !ALL.contains(key) || value == null) {
                return;
            }
            if (value instanceof String text) {
                if (!text.isBlank() && text.length() <= 256) {
                    safe.put(key, text);
                }
            } else if (value instanceof Number || value instanceof Boolean) {
                safe.put(key, value);
            }
        });
        return Collections.unmodifiableMap(safe);
    }

    public static void validate(
            Map<String, Object> values,
            String sourceText,
            Map<String, String> glossary
    ) {
        if (values == null) {
            throw invalid();
        }
        String text = PersianInputNormalizer.normalize(sourceText == null ? "" : sourceText);
        Map<String, String> safeGlossary = glossary == null ? Map.of() : glossary;

        for (Map.Entry<String, Object> entry : values.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (key == null || !ALL.contains(key) || value == null) {
                throw invalid();
            }

            if (NUMERIC.contains(key)) {
                BigDecimal decimal = decimal(value);
                if (decimal == null || !validRange(key, decimal) || !hasNumericEvidence(key, decimal, text)) {
                    throw invalid();
                }
            } else if (TEXT.contains(key)) {
                if (!(value instanceof String string)
                        || !validTextValue(key, string, text, safeGlossary)) {
                    throw invalid();
                }
            } else if (BOOLEAN.contains(key)) {
                if (!(value instanceof Boolean bool) || !hasBooleanEvidence(key, bool, text)) {
                    throw invalid();
                }
            } else {
                throw invalid();
            }
        }
    }

    private static BigDecimal decimal(Object value) {
        if (!(value instanceof Number)) {
            return null;
        }
        try {
            return new BigDecimal(value.toString());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static boolean validRange(String key, BigDecimal value) {
        if (value.signum() < 0 || value.precision() > 28 || Math.max(0, value.scale()) > 6) {
            return false;
        }
        if ("constructionYear".equals(key)) {
            return value.compareTo(new BigDecimal("1000")) >= 0
                    && value.compareTo(new BigDecimal("3000")) <= 0;
        }
        if (PERCENTAGES.contains(key)) {
            return value.compareTo(ONE_HUNDRED) <= 0;
        }
        if (DIMENSIONS.contains(key)) {
            return value.compareTo(MAX_DIMENSION) <= 0;
        }
        if (COUNTS.contains(key)) {
            return value.compareTo(new BigDecimal("10000")) <= 0;
        }
        if (MONEY.contains(key)) {
            return value.compareTo(MAX_MONEY) <= 0;
        }
        return true;
    }

    private static boolean hasNumericEvidence(String key, BigDecimal value, String text) {
        List<String> cues = NUMERIC_CUES.get(key);
        if (cues == null || !containsAny(text, cues)) {
            return false;
        }
        Matcher matcher = NUMBER.matcher(text);
        while (matcher.find()) {
            BigDecimal candidate = new BigDecimal(matcher.group());
            int suffixEnd = Math.min(text.length(), matcher.end() + 18);
            String suffix = text.substring(matcher.end(), suffixEnd);
            if (suffix.contains("میلیارد")) {
                candidate = candidate.multiply(new BigDecimal("1000000000"));
            } else if (suffix.contains("میلیون")) {
                candidate = candidate.multiply(new BigDecimal("1000000"));
            } else if (suffix.contains("هزار")) {
                candidate = candidate.multiply(new BigDecimal("1000"));
            }
            if (candidate.compareTo(value) == 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean validTextValue(
            String key,
            String value,
            String text,
            Map<String, String> glossary
    ) {
        String candidate = PersianInputNormalizer.normalize(value.trim());
        if (candidate.isBlank() || candidate.length() > 256 || containsControlCharacters(candidate)) {
            return false;
        }

        if ("currencyUnit".equals(key)) {
            String unit = value.trim().toUpperCase(Locale.ROOT);
            return ("TOMAN".equals(unit) && text.contains("تومان"))
                    || ("RIAL".equals(unit) && text.contains("ریال"));
        }

        String mapped = ENUM_TERMS.get(value.trim().toUpperCase(Locale.ROOT));
        if (mapped != null && text.contains(PersianInputNormalizer.normalize(mapped))) {
            return true;
        }
        if (text.contains(candidate)) {
            return true;
        }

        for (Map.Entry<String, String> term : glossary.entrySet()) {
            if (term.getKey() == null || term.getValue() == null) {
                continue;
            }
            String keyText = PersianInputNormalizer.normalize(term.getKey());
            String valueText = PersianInputNormalizer.normalize(term.getValue());
            if ((candidate.equals(keyText) || candidate.equals(valueText))
                    && (text.contains(keyText) || text.contains(valueText))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasBooleanEvidence(String key, boolean value, String text) {
        if ("isVacantLand".equals(key)) {
            return value
                    ? containsAny(text, List.of("زمین خالی", "زمین بایر", "فاقد بنا"))
                    : containsAny(text, List.of("ساختمان دارد", "بنا دارد", "ساخته شده"));
        }
        if ("isCorner".equals(key)) {
            return value
                    ? containsAny(text, List.of("نبش", "گوشه"))
                    : containsAny(text, List.of("میانی", "غیرنبش", "غیر نبش"));
        }

        String token = switch (key) {
            case "hasElevator" -> "آسانسور";
            case "hasParking" -> "پارکینگ";
            case "hasBasement" -> "زیرزمین";
            default -> "";
        };
        if (token.isBlank()) {
            return false;
        }
        boolean negative = text.contains(token + " ندارد")
                || text.contains(token + " نیست")
                || text.contains("بدون " + token)
                || text.contains("فاقد " + token);
        return value ? text.contains(token) && !negative : negative;
    }

    private static boolean containsAny(String text, List<String> values) {
        for (String value : values) {
            if (text.contains(value)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsControlCharacters(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> buildAll() {
        java.util.LinkedHashSet<String> values = new java.util.LinkedHashSet<>();
        values.addAll(NUMERIC);
        values.addAll(TEXT);
        values.addAll(BOOLEAN);
        return Set.copyOf(values);
    }

    private static IllegalStateException invalid() {
        return new IllegalStateException("AI_STRUCTURED_OUTPUT_INVALID");
    }
}
