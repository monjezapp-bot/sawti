package com.tarek.teko;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Wake word matching for continuous listening.
 *
 * The Arabic Vosk model does not contain the name "تيكو", so it will come back from the
 * recogniser as one of several near spellings. We accept those variants, plus an optional
 * "يا" in front, and we keep the rest of the sentence as the command.
 */
final class Wake {

    /** Spellings the recogniser is likely to produce for «تيكو» (normalised). */
    private static final List<String> VARIANTS = new ArrayList<>(Arrays.asList(
            "تيكو", "تيكوا", "تيكو", "تكو", "تكوا", "تكوو", "تيكه", "تيكة", "ديكو", "تيكو",
            "teko", "teco", "tiko", "tiku", "takoo", "tekko"));

    private Wake() {
    }

    /** Returns the command after the wake word, or null when the wake word is absent. */
    static String after(String heard) {
        if (heard == null) return null;
        String norm = Cmd.norm(heard);
        if (norm.isEmpty()) return null;

        // "يا تيكو ..." — drop the vocative too
        String n = norm;
        if (n.startsWith("يا ")) n = n.substring(3);

        for (String v : VARIANTS) {
            String nv = Cmd.norm(v);
            if (nv.isEmpty()) continue;
            if (n.equals(nv)) return "";
            if (n.startsWith(nv + " ")) return n.substring(nv.length() + 1).trim();
        }
        // the recogniser sometimes splits it into two short words: "تي كو"
        String[] w0 = n.split(" ");
        if (w0.length >= 2) {
            String joined = w0[0] + w0[1];
            for (String v : VARIANTS) {
                if (joined.equals(Cmd.norm(v))) {
                    StringBuilder sb = new StringBuilder();
                    for (int j = 2; j < w0.length; j++) {
                        if (sb.length() > 0) sb.append(' ');
                        sb.append(w0[j]);
                    }
                    return sb.toString();
                }
            }
        }

        // also accept the wake word anywhere in a short phrase ("تيكو افتح واتساب" heard with a prefix word)
        String[] words = n.split(" ");
        for (int i = 0; i < words.length && i < 3; i++) {
            for (String v : VARIANTS) {
                if (words[i].equals(Cmd.norm(v))) {
                    StringBuilder sb = new StringBuilder();
                    for (int j = i + 1; j < words.length; j++) {
                        if (sb.length() > 0) sb.append(' ');
                        sb.append(words[j]);
                    }
                    return sb.toString();
                }
            }
        }
        return null;
    }

    static boolean isWake(String heard) {
        String rest = after(heard);
        return rest != null && rest.isEmpty();
    }
}
