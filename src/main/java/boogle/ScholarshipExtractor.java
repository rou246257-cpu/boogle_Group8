
package boogle;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ScholarshipExtractor {

    private final HTMLHandler htmlHandler;

    private static final String NUMBER =
            "(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?";

    // 支援新臺幣、日圓、美元等常見表示方式
    private static final Pattern MONEY_PATTERN =
            Pattern.compile(
                "(?:NT\\$|US\\$|USD|TWD|JPY|" +
                "新臺幣|新台幣|臺幣|台幣|" +
                "日圓|日幣|美元)\\s*" +
                NUMBER +
                "\\s*(?:千萬元|百萬元|萬元|億元|" +
                "萬|千|億|元|日圓|円|美元)?" +
                "|" +
                NUMBER +
                "\\s*(?:千萬元|百萬元|萬元|" +
                "億元|萬|億|元|日圓|日幣|円|美元)",
                Pattern.CASE_INSENSITIVE
            );

    private static final Pattern NUMBER_PATTERN =
            Pattern.compile(NUMBER);

    public ScholarshipExtractor() {
        this.htmlHandler = new HTMLHandler();
    }

    // 從網址取得獎學金資料
    public Scholarship extract(String url)
            throws IOException {

        String html = htmlHandler.getHTML(url);
        String title = htmlHandler.extractTitle(html);
        String text = htmlHandler.extractText(html);

        if (title.isEmpty()) {
            title = "未提供標題";
        }

        Scholarship scholarship =
                new Scholarship(title, url);

        // 儲存摘要
        if (text.length() > 300) {
            scholarship.setDescription(
                    text.substring(0, 300)
            );
        } else {
            scholarship.setDescription(text);
        }

        scholarship.setDeadline(
                extractDeadline(text)
        );

        scholarship.setEligibility(
                extractEligibility(text)
        );

        scholarship.setAmount(
                extractAmount(text)
        );

        return scholarship;
    }

    // 擷取申請截止日期
    public String extractDeadline(String text) {

        if (text == null || text.isEmpty()) {
            return "未提供";
        }

        Pattern labelPattern = Pattern.compile(
                "(?:申請截止日期|截止日期|" +
                "申請截止|報名截止|申請期限)" +
                "[：:\\s]*" +
                "(.{0,100})"
        );

        Pattern datePattern = Pattern.compile(
                "(?:(?:20\\d{2}|1\\d{2})" +
                "\\s*[年/.-]\\s*)" +
                "\\d{1,2}\\s*[月/.-]\\s*" +
                "\\d{1,2}\\s*日?"
        );

        Matcher labelMatcher =
                labelPattern.matcher(text);

        while (labelMatcher.find()) {

            String candidate =
                    labelMatcher.group(1);

            Matcher dateMatcher =
                    datePattern.matcher(candidate);

            if (dateMatcher.find()) {
                return dateMatcher.group().trim();
            }
        }

        return "未提供";
    }

    // 擷取申請資格
    public String extractEligibility(String text) {

        if (text == null || text.isEmpty()) {
            return "未提供";
        }

        Pattern pattern = Pattern.compile(
                "(?:申請資格|申請對象|申請條件)" +
                "[：:]\\s*" +
                "([^。；;]{5,100})"
        );

        Matcher matcher = pattern.matcher(text);

        while (matcher.find()) {

            String candidate =
                    matcher.group(1).trim();

            if (containsAny(candidate,
                    "學生", "在學", "國籍",
                    "學歷", "年級", "成績",
                    "就讀", "研究生")) {

                return candidate;
            }
        }

        return "未提供";
    }

    // 擷取獎學金金額（改善版）
    public String extractAmount(String text) {

        if (text == null || text.isEmpty()) {
            return "未提供";
        }

        Matcher matcher =
                MONEY_PATTERN.matcher(text);

        while (matcher.find()) {

            String money =
                    matcher.group().trim();

            // 排除不完整的金額
            if (!isCompleteAmount(money)) {
                continue;
            }

            // 檢查金額附近的文字
            int start = Math.max(
                    0, matcher.start() - 60
            );

            int end = Math.min(
                    text.length(),
                    matcher.end() + 30
            );

            String context =
                    text.substring(start, end);

            // 金額必須與獎學金或補助相關
            boolean relevant = containsAny(
                    context,
                    "獎學金",
                    "獎助學金",
                    "助學金",
                    "獎助金",
                    "補助金額",
                    "補助",
                    "津貼",
                    "每月核發",
                    "每學期核發",
                    "scholarship",
                    "stipend"
            );

            if (!relevant) {
                continue;
            }

            // 避免把捐款金額當成學生可領金額
            if (containsAny(
                    context,
                    "捐贈", "捐款",
                    "募款", "捐助總額")) {
                continue;
            }

            return money;
        }

        return "未提供";
    }

    // 判斷金額是否完整
    private boolean isCompleteAmount(String money) {

        Matcher numberMatcher =
                NUMBER_PATTERN.matcher(money);

        if (!numberMatcher.find()) {
            return false;
        }

        String numberText =
                numberMatcher.group().replace(",", "");

        try {

            double value =
                    Double.parseDouble(numberText);

            // 取得數字後面的單位
            String suffix = money.substring(
                    numberMatcher.end()
            ).trim();

            boolean hasUnit = !suffix.isEmpty();

            boolean hasMultiplier =
                    suffix.contains("千") ||
                    suffix.contains("萬") ||
                    suffix.contains("億");

            // 例如「新臺幣 5」：沒有完整單位
            if (value < 1000 && !hasUnit) {
                return false;
            }

            // 例如「新臺幣 5 元」：
            // 金額過小且沒有倍數單位，先排除
            if (value < 100 && !hasMultiplier) {
                return false;
            }

            return value > 0;

        } catch (NumberFormatException e) {
            return false;
        }
    }

    // 判斷是否包含指定關鍵字
    private boolean containsAny(
            String text, String... keywords) {

        if (text == null) {
            return false;
        }

        String lowerText = text.toLowerCase();

        for (String keyword : keywords) {

            if (lowerText.contains(
                    keyword.toLowerCase())) {
                return true;
            }
        }

        return false;
    }
}
