
package boogle;

import java.io.IOException;
import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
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

    private static final Pattern DEADLINE_LABEL_PATTERN =
            Pattern.compile(
                    "(?:申請截止日期|截止日期|申請截止|" +
                    "報名截止|申請期限|申請繳件|繳件期限|" +
                    "繳交期限|繳交截止|" +
                    "上傳期限|申請日期|申請期間|報名期間|" +
                    "報名時間|報名日期|收件期間|收件日期|" +
                    "申請至|截止至|deadline|due date)" +
                    "[：:\\s]*([^。；;\\n]{0,100})",
                    Pattern.CASE_INSENSITIVE
            );

    private static final Pattern RANGE_END_PATTERN =
            Pattern.compile("(?:至|到|~|～|–|—)\\s*");

    private static final Pattern DATE_PATTERN =
            Pattern.compile(
                    "(?:(20\\d{2}|1\\d{2})\\s*[年/.-]\\s*)?" +
                    "(\\d{1,2})\\s*[月/.-]\\s*" +
                    "(\\d{1,2})\\s*日?"
            );

    private static final Pattern ACADEMIC_YEAR_PATTERN =
            Pattern.compile("(?<!\\d)(1\\d{2})\\s*學年度?");

    private static final Pattern ROC_YEAR_PATTERN =
            Pattern.compile("(?<!\\d)(1\\d{2})\\s*年");

    private static final Pattern PUBLISHED_YEAR_PATTERN =
            Pattern.compile(
                    "(?:published(?:\\s+(?:at|on))?|" +
                    "activity day|發布日期|發佈日期|" +
                    "刊登日期|張貼日期|發布時間|發佈時間)" +
                    "\\s*[:：]?\\s*(20\\d{2})\\s*[-/.年]",
                    Pattern.CASE_INSENSITIVE
            );

    private static final Pattern GENERIC_SCHOLARSHIP_TITLE_PATTERN =
            Pattern.compile(
                    "^\\s*(?:獎學金|獎助學金|助學金|scholarships?)" +
                    "(?:制度)?" +
                    "\\s*(?:[-–—:：|].*)?$",
                    Pattern.CASE_INSENSITIVE
            );

    private static final DateTimeFormatter DEADLINE_FORMAT =
            DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.ROOT);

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
                extractDeadline(title, text, url)
        );

        boolean listingPage =
                isScholarshipListingPage(title, text, url);
        scholarship.setEligibility(listingPage
                ? "未提供"
                : extractEligibility(text));
        scholarship.setAmount(extractAmount(title, text, url));

        return scholarship;
    }

    // 擷取申請截止日期
    public String extractDeadline(String text) {

        if (text == null || text.isEmpty()) {
            return "未提供";
        }

        return findLabeledDeadline(text, text);
    }

    public String extractDeadline(String title, String text) {

        String safeTitle = title == null ? "" : title;
        String safeText = text == null ? "" : text;
        String dateContext = safeTitle + " " + safeText;

        String titleDeadline =
                findLabeledDeadline(safeTitle, dateContext);

        if (!"未提供".equals(titleDeadline)) {
            return titleDeadline;
        }

        Matcher titleDateMatcher =
                DATE_PATTERN.matcher(safeTitle);

        while (titleDateMatcher.find()) {
            String contextStart = safeTitle.substring(
                    Math.max(0, titleDateMatcher.start() - 20),
                    titleDateMatcher.start()
            );
            String contextEnd = safeTitle.substring(
                    titleDateMatcher.end(),
                    Math.min(
                            safeTitle.length(),
                            titleDateMatcher.end() + 20
                    )
            );

            if (containsAny(contextStart + contextEnd,
                    "截止", "截至", "期限", "申請",
                    "報名", "繳交", "上傳", "deadline")) {
                String deadline = formatDeadline(
                        titleDateMatcher,
                        dateContext
                );

                if (deadline != null) {
                    return deadline;
                }
            }
        }

        return findLabeledDeadline(safeText, dateContext);
    }

    public String extractDeadline(
            String title, String text, String url) {

        if (isScholarshipListingPage(title, text, url)) {
            return "未提供";
        }

        return extractDeadline(title, text);
    }

    boolean isScholarshipListingPage(
            String title, String text, String url) {

        if (isTaggedNewsListing(url)) {
            return true;
        }

        String safeTitle = title == null ? "" : title;
        String safeText = text == null ? "" : text;

        boolean genericTitle = !containsAny(
                safeTitle,
                "獎學金", "獎助學金", "助學金",
                "scholarship", "申請", "截止"
        );
        boolean genericScholarshipTitle =
                GENERIC_SCHOLARSHIP_TITLE_PATTERN
                        .matcher(safeTitle)
                        .matches();

        boolean hasListingSections = containsAny(
                safeText,
                "獎學金公告",
                "校內外獎學金",
                "獎助學金(含辦法與表單)"
        );

        boolean scholarshipGuideTitle =
                containsAny(
                        safeTitle,
                        "獎學金", "獎助學金",
                        "助學金", "scholarship"
                )
                && containsAny(
                        safeTitle,
                        "指南", "懶人包", "總整理",
                        "一覽", "guide", "overview",
                        "roundup", "冷知識"
                );

        return genericScholarshipTitle
                || scholarshipGuideTitle
                || (genericTitle && hasListingSections);
    }

    private boolean isTaggedNewsListing(String url) {

        if (url == null || url.isEmpty()) {
            return false;
        }

        try {
            URI uri = URI.create(url);
            String path = uri.getPath();
            String query = uri.getRawQuery();

            return path != null
                    && path.matches("(?i).*/news/?")
                    && query != null
                    && query.toLowerCase(Locale.ROOT)
                            .contains("tags%5b%5d=");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private String findLabeledDeadline(
            String text, String dateContext) {

        Matcher labelMatcher =
                DEADLINE_LABEL_PATTERN.matcher(text);

        while (labelMatcher.find()) {
            String candidate = labelMatcher.group(1);
            Matcher rangeEndMatcher =
                    RANGE_END_PATTERN.matcher(candidate);

            if (rangeEndMatcher.find()) {
                Matcher endDateMatcher =
                        DATE_PATTERN.matcher(candidate);
                endDateMatcher.region(
                        rangeEndMatcher.end(),
                        candidate.length()
                );

                while (endDateMatcher.find()) {
                    String deadline =
                            formatDeadline(
                                    endDateMatcher,
                                    dateContext
                            );

                    if (deadline != null) {
                        return deadline;
                    }
                }
            }

            Matcher dateMatcher =
                    DATE_PATTERN.matcher(candidate);

            while (dateMatcher.find()) {
                String deadline =
                        formatDeadline(dateMatcher, dateContext);

                if (deadline != null) {
                    return deadline;
                }
            }
        }

        return "未提供";
    }

    private String formatDeadline(
            Matcher dateMatcher, String dateContext) {

        try {
            int year;
            String yearText = dateMatcher.group(1);

            if (yearText != null) {
                year = Integer.parseInt(yearText);
                if (year < 1911) {
                    year += 1911;
                }
            } else {
                year = inferAcademicYear(dateContext);
                if (year == 0) {
                    year = LocalDate.now().getYear();
                }
            }

            LocalDate deadline = LocalDate.of(
                    year,
                    Integer.parseInt(dateMatcher.group(2)),
                    Integer.parseInt(dateMatcher.group(3))
            );

            String formatted = deadline.format(DEADLINE_FORMAT);
            return deadline.isBefore(LocalDate.now())
                    ? formatted + "（已截止）"
                    : formatted;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private int inferAcademicYear(String text) {

        Matcher matcher =
                ACADEMIC_YEAR_PATTERN.matcher(text);

        if (matcher.find()) {
            return Integer.parseInt(matcher.group(1)) + 1911;
        }

        matcher = PUBLISHED_YEAR_PATTERN.matcher(text);
        if (matcher.find()) {
            return Integer.parseInt(matcher.group(1));
        }

        matcher = ROC_YEAR_PATTERN.matcher(text);
        if (matcher.find()) {
            return Integer.parseInt(matcher.group(1)) + 1911;
        }

        return 0;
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

            // 排除「1.7萬名學生」等人數，而非金額
            if (isPeopleCount(text, matcher.end())) {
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
                    "獎助總金額",
                    "發放總金額",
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
                    "捐助總額", "捐款總額",
                    "捐款金額", "捐款達",
                    "募款總額", "募款金額",
                    "募款達", "捐贈金額")) {
                continue;
            }

            return money;
        }

        return "未提供";
    }

    public String extractAmount(
            String title, String text, String url) {

        if (isScholarshipListingPage(title, text, url)) {
            return "未提供";
        }

        return extractAmount(text);
    }

    private boolean isPeopleCount(String text, int amountEnd) {

        int end = Math.min(text.length(), amountEnd + 24);
        String followingText =
                text.substring(amountEnd, end).stripLeading();

        return followingText.matches(
                "^(?:\\d+(?:\\.\\d+)?\\s*)?" +
                "(?:名|位|人)" +
                "(?:學生|同學|受惠學生|受惠者|" +
                "獲獎學生|次|受惠|[，,。；;、\\s]|$).*"
        );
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
