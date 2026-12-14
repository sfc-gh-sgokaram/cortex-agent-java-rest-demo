package com.snowflake.demo.pta;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Ground-truth check: every expected group must be matched by at least one alternative. */
public final class Evaluator {
    private Evaluator() {}

    private static String norm(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[\\s,]+", "");
    }

    /** Returns the expected groups that were NOT found in the answer (empty list = pass). */
    public static List<List<String>> missing(String answer, JsonNode expectedAll) {
        String a = norm(answer == null ? "" : answer);
        List<List<String>> missing = new ArrayList<>();
        for (JsonNode group : expectedAll) {
            List<String> alts = new ArrayList<>();
            boolean hit = false;
            for (JsonNode alt : group) {
                alts.add(alt.asText());
                if (a.contains(norm(alt.asText()))) hit = true;
            }
            if (!hit) missing.add(alts);
        }
        return missing;
    }

    /** True when the answer mentions the expected agreement id (grounding check, informational). */
    public static boolean citesAgreement(String answer, String agreementId) {
        return answer != null && agreementId != null && answer.toUpperCase(Locale.ROOT).contains(agreementId);
    }
}
