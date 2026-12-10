package boogle;

import java.text.Normalizer;

// 整理使用者輸入的搜尋關鍵字：處理全形字、多餘空白、特殊符號與過長的輸入
public final class QueryNormalizer {

    // 關鍵字最多保留幾個字
    public static final int MAX_LENGTH = 50;

    private QueryNormalizer() {
    }

    // 回傳整理後的關鍵字；如果沒有任何有效文字，回傳空字串
    public static String normalize(String query) {

        if (query == null) {
            return "";
        }

        // NFKC 會把全形英數字、全形空白轉成一般半形字元
        String text = Normalizer.normalize(query, Normalizer.Form.NFKC);

        // 控制字元（例如換行、Tab）換成空白
        text = text.replaceAll("\\p{Cntrl}", " ");

        // 連續空白縮成一個，並去掉前後空白
        text = text.replaceAll("\\s+", " ").trim();

        // 限制長度（以字元數計算，避免把中文字切壞）
        if (text.codePointCount(0, text.length()) > MAX_LENGTH) {
            int end = text.offsetByCodePoints(0, MAX_LENGTH);
            text = text.substring(0, end).trim();
        }

        // 至少要有一個文字或數字，純符號（例如 !!!、@#$）視為無效
        if (!containsLetterOrDigit(text)) {
            return "";
        }

        return text;
    }

    // 關鍵字沒有獎學金相關字詞時，依語言補上（Tavily 搜尋與 Google 比較連結共用）
    public static String withScholarshipWord(String query) {

        String lower = query.toLowerCase(java.util.Locale.ROOT);

        boolean hasWord = query.contains("獎學金")
                || query.contains("獎助學金")
                || query.contains("助學金")
                || query.contains("奨学金")
                || query.contains("장학금")
                || lower.contains("scholarship");

        return hasWord ? query : query + " " + scholarshipWordFor(query);
    }

    // 依關鍵字的語言，決定要補上的「獎學金」字詞
    public static String scholarshipWordFor(String query) {

        boolean hasHan = false;

        for (int i = 0; i < query.length(); ) {
            int c = query.codePointAt(i);
            Character.UnicodeScript script = Character.UnicodeScript.of(c);

            // 有平假名或片假名，判斷為日文
            if (script == Character.UnicodeScript.HIRAGANA
                    || script == Character.UnicodeScript.KATAKANA) {
                return "奨学金";
            }

            // 有韓文字母，判斷為韓文
            if (script == Character.UnicodeScript.HANGUL) {
                return "장학금";
            }

            if (script == Character.UnicodeScript.HAN) {
                hasHan = true;
            }

            i += Character.charCount(c);
        }

        // 有中文字用「獎學金」，其他語言（英文等）用 scholarship
        return hasHan ? "獎學金" : "scholarship";
    }

    private static boolean containsLetterOrDigit(String text) {

        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            if (Character.isLetterOrDigit(c)) {
                return true;
            }
            i += Character.charCount(c);
        }

        return false;
    }
}
