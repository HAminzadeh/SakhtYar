package com.sakhtyar.knowledge.rag;

import com.sakhtyar.knowledge.application.KnowledgeTextNormalizer;

import java.util.*;

import static com.sakhtyar.knowledge.rag.RagEvidence.Subject;

/**
 * Local, deterministic lexical and character n-gram baseline. NOT a semantic embedding model.
 */
public final class PersianRagRanking {
    public static final String VERSION = "AI06-FA-ALIAS-NGRAM-1";
    private static final double NGRAM_THRESHOLD = 0.72;
    private static final Map<Subject, List<String>> ALIASES = Map.of(
        Subject.MAX_FLOORS, List.of("طبقات", "طبقه", "تعداد طبقات", "طبقات مجاز", "تعداد طبقه", "max floors"),
        Subject.MAX_FAR, List.of("تراکم ساختمانی", "تراکم", "نسبت زیربنا", "ضریب تراکم", "far", "max far"),
        Subject.MAX_COVERAGE_PERCENT, List.of("سطح اشغال", "درصد اشغال", "سطح اشغال ساختمان", "coverage percent"),
        Subject.MIN_PASSAGE_WIDTH, List.of("عرض گذر", "عرض معبر", "عرض کوچه", "پهنای گذر", "passage width"),
        Subject.MIN_FRONTAGE, List.of("بر ملک", "عرض ملک", "بر زمین", "عرض زمین", "frontage"),
        Subject.MAX_HEIGHT, List.of("ارتفاع ساختمان", "ارتفاع مجاز", "ارتفاع بنا", "ارتفاع", "building height"));

    private PersianRagRanking() {
    }

    static String normalize(String s) {
        String n = KnowledgeTextNormalizer.normalize(s);
        StringBuilder b = new StringBuilder(n.length());
        n.codePoints().forEach(cp -> {
            int digit = Character.digit(cp, 10);
            if (digit >= 0) b.append(digit);
            else if (Character.isLetter(cp)) b.appendCodePoint(cp);
            else b.append(' ');
        });
        return b.toString().replaceAll(" +", " ").trim();
    }

    static Map<Subject, Double> scores(String query, RagRequest.Mode mode) {
        String q = normalize(query);
        if (q.isEmpty()) return Map.of();
        String[] words = q.split(" ");
        if (words.length > 100) throw RagRequest.invalid();
        Map<Subject, Double> scores = new EnumMap<>(Subject.class);
        for (Subject subject : Subject.values()) {
            double lexical = 0, fuzzy = 0;
            for (String phrase : ALIASES.get(subject)) {
                String alias = normalize(phrase);
                if ((" " + q + " ").contains(" " + alias + " ")) lexical = 1;
                // Compare equal-sized token windows; do not score arbitrarily long unrelated questions.
                int width = alias.split(" ").length;
                if (alias.length() < 5) continue; // short tokens require an exact lexical match
                for (int i = 0; i + width <= words.length; i++) {
                    String segment = String.join(" ", Arrays.copyOfRange(words, i, i + width));
                    fuzzy = Math.max(fuzzy, dice(alias, segment));
                }
            }
            double score = switch (mode) {
                case LEXICAL -> lexical;
                case CHAR_NGRAM -> lexical == 1 ? 1 : (fuzzy >= NGRAM_THRESHOLD ? fuzzy : 0);
                case HYBRID -> lexical == 1 ? 0.75 + 0.25 * fuzzy : (fuzzy >= NGRAM_THRESHOLD ? 0.5 * fuzzy : 0);
            };
            if (score > 0) scores.put(subject, score);
        }
        return Collections.unmodifiableMap(scores);
    }

    private static Set<String> grams(String s) {
        int[] cp = ("^" + s + "$").codePoints().toArray();
        Set<String> result = new HashSet<>();
        for (int width = 2; width <= 3; width++)
            for (int i = 0; i + width <= cp.length; i++) result.add(new String(cp, i, width));
        return result;
    }

    private static double dice(String a, String b) {
        Set<String> x = grams(a), y = grams(b);
        if (x.isEmpty() || y.isEmpty()) return 0;
        long common = x.stream().filter(y::contains).count();
        return 2.0 * common / (x.size() + y.size());
    }
}
