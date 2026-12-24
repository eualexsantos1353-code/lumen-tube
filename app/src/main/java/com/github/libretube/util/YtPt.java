package com.github.libretube.util;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * VIBE: YouTube is asked in Brazilian Portuguese, so the titles come the way the channel wrote them (or in Portuguese)
 * and never in English. The engine that reads the answer only understands English numbers and dates ("1.2K views",
 * "3 days ago"), and would read "1,2 mil visualizações" as 1. So the counts and dates, and nothing else, are put in the
 * form it understands before it reads them. Titles, names, descriptions and comments are never touched.
 */
public final class YtPt {
    private YtPt() { }

    private static final Pattern API = Pattern.compile("https://www\\.youtube\\.com/youtubei/v1/(browse|search|next)(\\?.*)?");
    private static final String NUM = "(\\d[\\d.,]*)(?: ?(milh\u00e3o|milh\u00f5es|bilh\u00e3o|bilh\u00f5es|mil|mi|bi)\\b)?";
    private static final Pattern COUNT = Pattern.compile("^" + NUM + "(?: de)?(?: (\\p{L}+)(?: agora)?)?$");
    private static final Pattern AGO = Pattern.compile("^(\\p{Lu}[\\p{L} ]{0,28} )?h\u00e1 (\\d+) (segundo|minuto|hora|dia|semana|m\u00eas|mes|ano)(?:s|es)?( \\(editado\\))?$");
    private static final Pattern DAY = Pattern.compile("^(?:\\p{Lu}[\\p{L} ]{0,28} )?(\\d{1,2}) de (jan|fev|mar|abr|mai|jun|jul|ago|set|out|nov|dez)\\.? de (\\d{4})$");
    private static final Pattern SOON = Pattern.compile("^(Estreia|Programad[oa]|Agendad[oa])[^\\d]{0,12}(\\d{1,2})/(\\d{1,2})/(\\d{4}),?(?: \u00e0s)? (\\d{1,2}):(\\d{2})$");
    private static final Pattern PEOPLE = Pattern.compile(NUM + "(?: de)?(?: outras)? pessoas");
    private static final String[] MONTHS = {"jan", "fev", "mar", "abr", "mai", "jun", "jul", "ago", "set", "out", "nov", "dez"};
    private static final String[] EN = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};

    /** only the lists and the page of a video; the player itself stays as it was (its answers are checked by their English words) */
    public static boolean applies(final String url, final String body) {
        return body != null && API.matcher(url).matches() && body.contains("\"clientName\":\"WEB\"");
    }

    public static String ask(final String body) {
        return body.replaceAll("\"hl\":\"[^\"]*\"", "\"hl\":\"pt\"").replace("\"gl\":\"GB\"", "\"gl\":\"BR\"");
    }

    /** the whole answer, with the counts and dates readable */
    public static String read(final String json) {
        final int n = json.length();
        StringBuilder out = null;
        int copied = 0;
        int i = json.indexOf('"');
        String key = "";
        // where the text of a title or of a comment starts: it is left alone
        int alone = -100;
        while (i >= 0 && i < n) {
            int e = i + 1;
            while (e < n && json.charAt(e) != '"') e += json.charAt(e) == '\\' ? 2 : 1;
            if (e >= n) break;
            int a = e + 1;
            while (a < n && json.charAt(a) <= ' ') a++;
            if (a < n && json.charAt(a) == ':') {
                int b = a + 1;
                while (b < n && json.charAt(b) <= ' ') b++;
                key = e - i < 40 ? json.substring(i + 1, e) : "";
                if (b < n && json.charAt(b) == '{' && (key.equals("title") || key.equals("content"))) alone = b;
            } else if (e - i > 2 && e - i < 200) {
                final String s = json.substring(i + 1, e);
                final String r = value(key, s, i - alone < 28);
                if (r != null) {
                    if (out == null) out = new StringBuilder(n + 64);
                    out.append(json, copied, i + 1).append(r);
                    copied = e;
                }
            }
            i = json.indexOf('"', e + 1);
        }
        return out == null ? json : out.append(json, copied, n).toString();
    }

    private static String value(final String key, final String raw, final boolean own) {
        final char c = raw.charAt(0);
        if (c == '[') {
            if (raw.equals("[V\u00eddeo privado]")) return "[Private video]";
            return raw.equals("[V\u00eddeo exclu\u00eddo]") || raw.equals("[V\u00eddeo removido]") ? "[Deleted video]" : null;
        }
        if (own) return null;
        if (key.equals("accessibilityText") || key.equals("label")) return people(raw);
        if (raw.length() > 80) return null;
        final String s = raw.replace("\\u00a0", " ").replace('\u00a0', ' ').replace('\u202f', ' ').trim();
        if (s.indexOf('\u2022') < 0) return part(s);
        boolean any = false;
        final StringBuilder all = new StringBuilder();
        for (final String p : s.split("\u2022")) {
            final String r = part(p.trim());
            any |= r != null;
            all.append(all.length() == 0 ? "" : " \u2022 ").append(r == null ? p.trim() : r);
        }
        return any ? all.toString() : null;
    }

    private static String part(final String s) {
        if (s.isEmpty()) return null;
        if (s.equals("Nenhuma visualiza\u00e7\u00e3o") || s.equals("Sem visualiza\u00e7\u00f5es")) return "No views";
        if (s.startsWith("Recomendado para voc\u00ea")) return "Recommended for you";
        Matcher m = COUNT.matcher(s);
        if (m.matches()) {
            final String noun = m.group(3) == null ? "" : noun(m.group(3).toLowerCase(Locale.ROOT));
            // nothing to do: just a number, or a word that isn't a count of YouTube's
            if (noun == null || noun.isEmpty() && m.group(2) == null) return null;
            final String v = plain(m.group(1), m.group(2));
            return v == null ? null : noun.isEmpty() ? v : v + " " + noun;
        }
        m = AGO.matcher(s);
        if (m.matches()) {
            final String u = m.group(3);
            final String en = u.equals("segundo") ? "second" : u.equals("minuto") ? "minute" : u.equals("hora") ? "hour" : u.equals("dia") ? "day"
                    : u.equals("semana") ? "week" : u.equals("ano") ? "year" : "month";
            return (m.group(1) != null && m.group(1).startsWith("Estre") ? "Premiered " : "") + m.group(2) + " " + en
                    + (m.group(2).equals("1") ? "" : "s") + " ago" + (m.group(4) == null ? "" : " (edited)");
        }
        m = DAY.matcher(s);
        if (m.matches()) {
            for (int k = 0; k < 12; k++) if (MONTHS[k].equals(m.group(2))) return EN[k] + " " + two(m.group(1)) + ", " + m.group(3);
        }
        m = SOON.matcher(s);
        if (m.matches()) {
            return (m.group(1).equals("Estreia") ? "Premieres " : "Scheduled for ") + two(m.group(2)) + "/" + two(m.group(3)) + "/" + m.group(4)
                    + ", " + two(m.group(5)) + ":" + m.group(6);
        }
        return null;
    }

    private static String people(final String s) {
        final Matcher m = PEOPLE.matcher(s.replace('\u00a0', ' '));
        if (!m.find()) return null;
        final String v = plain(m.group(1), m.group(2));
        return v == null ? null : "along with " + v + " other people";
    }

    private static String two(final String d) { return d.length() == 1 ? "0" + d : d; }

    private static String noun(final String w) {
        if (w.startsWith("visualiza")) return "views";
        if (w.startsWith("inscrit")) return "subscribers";
        if (w.startsWith("v\u00eddeo")) return "videos";
        if (w.startsWith("assistindo") || w.startsWith("espectador")) return "watching";
        if (w.startsWith("aguardando") || w.startsWith("esperando")) return "waiting";
        if (w.startsWith("coment\u00e1rio")) return "Comments";
        return w.startsWith("resposta") ? "replies" : null;
    }

    /** "1,2" + "mil" = 1200; "1.234.567" = 1234567 */
    private static String plain(final String num, final String unit) {
        if (unit == null) return num.replaceAll("[.,]", "");
        final int by = unit.equals("mil") ? 3 : unit.startsWith("b") ? 9 : 6;
        try {
            return new BigDecimal(num.replace(".", "").replace(',', '.')).movePointRight(by).toBigInteger().toString();
        } catch (final NumberFormatException e) {
            return null;
        }
    }
}
