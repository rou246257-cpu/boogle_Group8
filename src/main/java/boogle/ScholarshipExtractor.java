
package boogle;

import java.io.IOException;
import java.net.URI;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ScholarshipExtractor {

    private final HTMLHandler htmlHandler;

    private static final String UNKNOWN = "未提供";

    private static final int FLAGS =
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    // ==========================================
    // 1. 多語言金額格式
    // ==========================================

    private static final String NUMBER =
            "(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?";

    private static final String CURRENCY =
            "(?:NT\\$|US\\$|HK\\$|USD|TWD|JPY|KRW|EUR|GBP|" +
            "新臺幣|新台幣|臺幣|台幣|日圓|日幣|美元|" +
            "韓元|韓幣|歐元|英鎊|¥|￥|₩|€|£|\\$)";

    private static final String UNIT =
            "(?:千萬元|百萬元|萬元|億元|万円|만원|" +
            "日圓|日幣|美元|韓元|韓幣|歐元|英鎊|" +
            "dollars?|yen|won|euros?|pounds?|" +
            "USD|TWD|JPY|KRW|EUR|GBP|元|円|원)";

    private static final String RANGE =
            "\\s*(?:-|–|—|~|～|至|到|\\bto\\b)\\s*";

    // 優先比對金額區間，再比對單一金額

    private static final Pattern MONEY_PATTERN =
            Pattern.compile(

                    "(?<![\\d,.])(?:" +

                    CURRENCY + "\\s*" + NUMBER +
                    "(?:\\s*" + UNIT + ")?" +
                    RANGE +
                    "(?:" + CURRENCY + "\\s*)?" +
                    NUMBER + "(?:\\s*" + UNIT + ")?" +

                    "|" +

                    NUMBER + "(?:\\s*" + UNIT + ")?" +
                    RANGE + NUMBER + "\\s*" + UNIT +

                    "|" +

                    CURRENCY + "\\s*" + NUMBER +
                    "(?:\\s*" + UNIT + ")?" +

                    "|" +

                    NUMBER + "\\s*" + UNIT +

                    ")(?!\\d)", FLAGS
            );

    // ==========================================
    // 2. 截止日期格式
    // ==========================================

    private static final String DEADLINE_LABELS =
            "申請截止日期|報名截止日期|截止日期|" +
            "申請截止|報名截止|申請期限|" +
            "繳件期限|繳交期限|繳交截止|" +
            "申請期間|報名期間|收件期間|" +
            "申請至|截止至|" +
            "\\bapplication deadline\\b|" +
            "\\bsubmission deadline\\b|" +
            "\\bclosing date\\b|\\bdeadline\\b|" +
            "\\bapplication period\\b|\\bapply by\\b|" +
            "応募締切|応募期限|申請期限|" +
            "募集期間|応募期間|申請期間|" +
            "締切日|締め切り|締切|" +
            "지원 마감일|신청 마감일|" +
            "접수 마감|신청 기간|접수 기간|" +
            "지원 기간|마감일|마감";

    private static final Pattern DEADLINE_LABEL_PATTERN =
            Pattern.compile(DEADLINE_LABELS, FLAGS);

    private static final String MONTHS =
            "January|February|March|April|May|June|" +
            "July|August|September|October|November|December|" +
            "Jan|Feb|Mar|Apr|Jun|Jul|Aug|Sep|Sept|Oct|Nov|Dec";

    private static final String EAST_DATE =
            "(?:(?:民國\\s*)?(?:20\\d{2}|1\\d{2})" +
            "\\s*[年년/.-]\\s*)?" +
            "\\d{1,2}\\s*[月월/.-]\\s*" +
            "\\d{1,2}\\s*[日일]?";

    private static final String ENGLISH_DATE =
            "(?:" + MONTHS + ")\\.?\\s+" +
            "\\d{1,2}(?:st|nd|rd|th)?" +
            "(?:\\s*,?\\s*20\\d{2})?";

    private static final String REVERSE_DATE =
            "\\d{1,2}(?:st|nd|rd|th)?\\s+" +
            "(?:" + MONTHS + ")\\.?" +
            "(?:\\s*,?\\s*20\\d{2})?";

    private static final String ANY_DATE =
            "(?:" + EAST_DATE + "|" +
            ENGLISH_DATE + "|" + REVERSE_DATE + ")";

    // 日期必須緊鄰截止日期標籤
    // 不再從標籤後方任意 150 字中尋找日期

    private static final Pattern DIRECT_DATE_PATTERN =
            Pattern.compile(

                    "^\\s*[:：=]?\\s*" +
                    "(?:(?:is|on|by|from|until|為|自|至)" +
                    "\\s+)*" +

                    "(" + ANY_DATE + ")" +

                    "(?:\\s*(?:至|到|~|～|–|—|から|" +
                    "\\bto\\b|\\buntil\\b|-)\\s*" +
                    "(" + ANY_DATE + "))?",

                    FLAGS
            );

    private static final Pattern EAST_DATE_PATTERN =
            Pattern.compile(

                    "^(?:(?:民國\\s*)?(20\\d{2}|1\\d{2})" +
                    "\\s*[年년/.-]\\s*)?" +
                    "(\\d{1,2})\\s*[月월/.-]\\s*" +
                    "(\\d{1,2})\\s*[日일]?$"
            );

    private static final Pattern ENGLISH_DATE_PATTERN =
            Pattern.compile(

                    "^(" + MONTHS + ")\\.?\\s+" +
                    "(\\d{1,2})(?:st|nd|rd|th)?" +
                    "(?:\\s*,?\\s*(20\\d{2}))?$",

                    FLAGS
            );

    private static final Pattern REVERSE_DATE_PATTERN =
            Pattern.compile(

                    "^(\\d{1,2})(?:st|nd|rd|th)?\\s+" +
                    "(" + MONTHS + ")\\.?" +
                    "(?:\\s*,?\\s*(20\\d{2}))?$",

                    FLAGS
            );

    private static final DateTimeFormatter DEADLINE_FORMAT =
            DateTimeFormatter.ofPattern(
                    "yyyy年M月d日", Locale.ROOT
            );

    // ==========================================
    // 3. 多語言申請資格標籤
    // ==========================================

    private static final String ELIGIBILITY_LABELS =

            "申請資格|申請對象|申請條件|" +
            "申請者資格|適用對象|補助對象|" +

            "\\beligibility requirements\\b|" +
            "\\beligible applicants\\b|" +
            "\\beligibility criteria\\b|" +
            "\\bapplication requirements\\b|" +
            "\\bwho can apply\\b|" +
            "\\beligibility\\b|" +

            "応募資格|応募条件|申請資格|" +
            "対象者|対象学生|支給対象|" +

            "지원 자격|신청 자격|지원 대상|" +
            "신청 대상|지원 조건|지원자격|" +
            "지원 요건";

    private static final Pattern ELIGIBILITY_PATTERN =
            Pattern.compile(
                    "(?:" + ELIGIBILITY_LABELS + ")" +
                    "\\s*[:：]?\\s*", FLAGS
            );

    private static final Pattern SECTION_END =
            Pattern.compile(

                    "申請方式|申請辦法|申請流程|" +
                    "申請文件|應繳文件|申請截止|" +
                    "獎學金金額|補助金額|" +

                    "\\bhow to apply\\b|" +
                    "\\bapplication deadline\\b|" +
                    "\\bapplication procedure\\b|" +
                    "\\brequired documents\\b|" +
                    "\\bscholarship amount\\b|" +
                    "\\baward amount\\b|" +

                    "応募方法|申請方法|募集期間|" +
                    "提出書類|必要書類|支給額|給付額|" +

                    "신청 방법|지원 방법|제출 서류|" +
                    "신청 기간|접수 기간|지원 금액|" +
                    "선발 절차|장학금 금액",

                    FLAGS
            );

    private static final Pattern GENERIC_TITLE_PATTERN =
            Pattern.compile(

                    "^\\s*(?:獎學金|獎助學金|助學金|" +
                    "scholarships?|奨学金|장학금)" +
                    "(?:制度)?\\s*" +
                    "(?:[-–—:：|].*)?$",

                    FLAGS
            );

    // ==========================================
    // 4. 建構子
    // ==========================================

    public ScholarshipExtractor() {

        this.htmlHandler = new HTMLHandler();
    }

    // ==========================================
    // 5. 從網址取得獎學金資料
    // ==========================================

    public Scholarship extract(String url)
            throws IOException {

        String html = htmlHandler.getHTML(url);

        String title = htmlHandler.extractTitle(html);

        String text = htmlHandler.extractMainText(html);

        if (text.isBlank()) {

            text = htmlHandler.extractText(html);
        }

        if (title.isBlank()) {

            title = "未提供標題";
        }

        Scholarship scholarship =
                new Scholarship(title, url);

        scholarship.setContentText(text);

        scholarship.setDescription(
                shortenText(text, 300)
        );

        boolean listingPage =
                isScholarshipListingPage(
                        title, text, url
                );

        scholarship.setListingPage(listingPage);

        scholarship.setDeadline(
                extractDeadline(title, text, url)
        );

        scholarship.setEligibility(
                listingPage
                        ? UNKNOWN
                        : extractEligibility(text)
        );

        scholarship.setAmount(
                extractAmount(title, text, url)
        );

        return scholarship;
    }

    // ==========================================
    // 6. 擷取截止日期
    // ==========================================

    public String extractDeadline(String text) {

        return findLabeledDeadline(
                normalize(text)
        );
    }

    public String extractDeadline(
            String title, String text) {

        String titleDeadline =
                findLabeledDeadline(
                        normalize(title)
                );

        if (!UNKNOWN.equals(titleDeadline)) {

            return titleDeadline;
        }

        return findLabeledDeadline(
                normalize(text)
        );
    }

    public String extractDeadline(
            String title,
            String text,
            String url) {

        if (isScholarshipListingPage(
                title, text, url)) {

            return UNKNOWN;
        }

        return extractDeadline(title, text);
    }

    private String findLabeledDeadline(String text) {

        if (text.isBlank()) {

            return UNKNOWN;
        }

        Matcher matcher =
                DEADLINE_LABEL_PATTERN.matcher(text);

        Set<String> dates =
                new LinkedHashSet<>();

        while (matcher.find()) {

            int end = Math.min(
                    text.length(),
                    matcher.end() + 100
            );

            String candidate =
                    text.substring(
                            matcher.end(), end
                    );

            // 日期必須直接接在截止標籤後方

            Matcher dateMatcher =
                    DIRECT_DATE_PATTERN.matcher(
                            candidate
                    );

            if (!dateMatcher.find()) {

                continue;
            }

            String firstDate =
                    dateMatcher.group(1);

            String secondDate =
                    dateMatcher.group(2);

            String label =
                    matcher.group();

            // 申請期間必須有結束日期
            // 避免將開始日期當成截止日期

            boolean period = containsAny(
                    label,
                    "期間", "period", "기간"
            );

            if (period && secondDate == null) {

                continue;
            }

            String selected =
                    secondDate == null
                            ? firstDate
                            : secondDate;

            String formatted =
                    parseDate(selected);

            if (!UNKNOWN.equals(formatted)) {

                dates.add(formatted);
            }
        }

        // 多個不同截止日期可能屬於不同方案

        if (dates.size() != 1) {

            return UNKNOWN;
        }

        return dates.iterator().next();
    }

    private String parseDate(String value) {

        value = normalize(value);

        Matcher matcher =
                EAST_DATE_PATTERN.matcher(value);

        if (matcher.matches()) {

            return formatDeadline(

                    matcher.group(1),

                    Integer.parseInt(
                            matcher.group(2)
                    ),

                    Integer.parseInt(
                            matcher.group(3)
                    )
            );
        }

        matcher =
                ENGLISH_DATE_PATTERN.matcher(value);

        if (matcher.matches()) {

            return formatDeadline(

                    matcher.group(3),

                    monthNumber(
                            matcher.group(1)
                    ),

                    Integer.parseInt(
                            matcher.group(2)
                    )
            );
        }

        matcher =
                REVERSE_DATE_PATTERN.matcher(value);

        if (matcher.matches()) {

            return formatDeadline(

                    matcher.group(3),

                    monthNumber(
                            matcher.group(2)
                    ),

                    Integer.parseInt(
                            matcher.group(1)
                    )
            );
        }

        return UNKNOWN;
    }

    private String formatDeadline(
            String yearText,
            int month,
            int day) {

        try {

            // 不使用發布年份推定截止年份

            if (yearText == null) {

                LocalDate.of(2000, month, day);

                return month + "月" + day +
                        "日（年份未確認）";
            }

            int year =
                    Integer.parseInt(yearText);

            // 民國年轉西元年

            if (year < 1911) {

                year += 1911;
            }

            LocalDate date =
                    LocalDate.of(year, month, day);

            String formatted =
                    date.format(DEADLINE_FORMAT);

            if (date.isBefore(LocalDate.now())) {

                return formatted + "（已截止）";
            }

            return formatted;

        } catch (RuntimeException e) {

            return UNKNOWN;
        }
    }

    private int monthNumber(String month) {

        String value =
                month.toLowerCase(Locale.ROOT);

        if (value.startsWith("jan")) return 1;
        if (value.startsWith("feb")) return 2;
        if (value.startsWith("mar")) return 3;
        if (value.startsWith("apr")) return 4;
        if (value.startsWith("may")) return 5;
        if (value.startsWith("jun")) return 6;
        if (value.startsWith("jul")) return 7;
        if (value.startsWith("aug")) return 8;
        if (value.startsWith("sep")) return 9;
        if (value.startsWith("oct")) return 10;
        if (value.startsWith("nov")) return 11;
        if (value.startsWith("dec")) return 12;

        return 0;
    }

    // ==========================================
    // 7. 擷取申請資格
    // ==========================================

    public String extractEligibility(String text) {

        text = normalize(text);

        if (text.isBlank()) {

            return UNKNOWN;
        }

        Matcher matcher =
                ELIGIBILITY_PATTERN.matcher(text);

        String best = UNKNOWN;

        int bestScore = 0;

        while (matcher.find()) {

            int end = Math.min(
                    text.length(),
                    matcher.end() + 600
            );

            String candidate =
                    text.substring(
                            matcher.end(), end
                    ).trim();

            // 排除目錄、標題及文章前言

            if (isInvalidEligibility(candidate)) {

                continue;
            }

            // 遇到下一個欄位時停止擷取

            Matcher sectionMatcher =
                    SECTION_END.matcher(candidate);

            if (sectionMatcher.find()) {

                candidate =
                        candidate.substring(
                                0,
                                sectionMatcher.start()
                        ).trim();
            }

            if (candidate.length() < 5) {

                continue;
            }

            int score =
                    eligibilityScore(candidate);

            // 至少具有具體資格特徵

            if (score < 2) {

                continue;
            }

            candidate =
                    shortenText(candidate, 300);

            if (score > bestScore) {

                bestScore = score;

                best = candidate;
            }
        }

        return best;
    }

    private boolean isInvalidEligibility(
            String text) {

        String value =
                normalize(text)
                        .toLowerCase(Locale.ROOT);

        if (value.startsWith(",")
                || value.startsWith(")")
                || value.startsWith("・")
                || value.startsWith("&")
                || value.startsWith("and how")
                || value.startsWith("and application")
                || value.startsWith("amount")
                || value.startsWith("応募方法")) {

            return true;
        }

        String beginning =
                value.substring(
                        0,
                        Math.min(value.length(), 100)
                );

        return containsAny(

                beginning,

                "table of contents",
                "studying in japan is a dream",
                "updated on",
                "written by",
                "目次",
                "목차",
                "目錄",
                "向け情報を更新",
                "継続願",
                "준비 체크리스트"
        );
    }

    private int eligibilityScore(String text) {

        int score = 0;

        // 國籍條件

        if (containsAny(
                text,
                "國籍", "本國籍", "外國籍",
                "nationality", "citizen",
                "国籍", "국적")) {

            score += 2;
        }

        // 年齡條件

        if (containsAny(
                text,
                "年齡", "未滿", "年滿",
                "aged", "years old",
                "年齢", "歳未満",
                "나이", "연령", "세 미만")) {

            score += 2;
        }

        // 學歷與在學條件

        if (containsAny(
                text,
                "在學", "就讀", "畢業",
                "學籍", "學歷", "在校生",
                "enrolled", "degree",
                "undergraduate students",
                "graduate students",
                "international students",
                "international student",
                "在籍", "在学", "卒業",
                "留学生", "外国人学生",
                "재학", "졸업", "학력",
                "유학생")) {

            score += 2;
        }

        // 成績條件

        if (containsAny(
                text,
                "成績", "平均分數",
                "GPA", "CGPA",
                "academic performance",
                "academic record",
                "成績", "성적")) {

            score += 2;
        }

        // 經濟條件

        if (containsAny(
                text,
                "低收入", "中低收入",
                "經濟困難", "家庭收入",
                "financial need",
                "financial hardship",
                "経済的理由",
                "소득", "경제적")) {

            score += 2;
        }

        // 明確的資格要求

        if (containsAny(
                text,
                "必須", "須符合", "限於",
                "must be", "must have",
                "must hold", "at least",
                "者である", "以上", "以下",
                "이상", "이하", "충족")) {

            score += 2;
        }

        // 語言及簽證條件

        if (containsAny(
                text,
                "語言能力", "語言檢定",
                "student visa",
                "TOEFL", "IELTS",
                "JLPT", "TOPIK",
                "在留資格")) {

            score += 2;
        }

        // 避免將申請手續誤認為資格

        if (containsAny(
                text,
                "継続願", "續領手續",
                "renewal procedure",
                "준비 체크리스트")) {

            score -= 4;
        }

        return score;
    }

    // ==========================================
    // 8. 擷取獎學金金額
    // ==========================================

    public String extractAmount(String text) {

        text = normalize(text);

        if (text.isBlank()) {

            return UNKNOWN;
        }

        Matcher matcher =
                MONEY_PATTERN.matcher(text);

        String bestAmount = UNKNOWN;

        int bestScore = 0;

        Set<String> bestCandidates =
                new LinkedHashSet<>();

        while (matcher.find()) {

            String money =
                    matcher.group().trim();

            if (isPeopleCount(
                    text, matcher.end())) {

                continue;
            }

            String before =
                    text.substring(

                            Math.max(
                                    0,
                                    matcher.start() - 90
                            ),

                            matcher.start()
                    );

            String after =
                    text.substring(

                            matcher.end(),

                            Math.min(
                                    text.length(),
                                    matcher.end() + 45
                            )
                    );

            String context =
                    before + " " + money + " " + after;

            if (!containsAny(

                    context,

                    "獎學金", "獎助", "補助",
                    "津貼", "給付", "發放",

                    "scholarship", "stipend",
                    "allowance", "grant",
                    "award", "financial aid",

                    "奨学金", "支給額",
                    "給付額", "月額",

                    "장학금", "지원금",
                    "지급액", "지원 금액"

            )) {

                continue;
            }

            // 排除募款、捐款及一般費用

            if (containsAny(

                    before,

                    "捐款總額", "募款金額",
                    "捐贈金額", "donation",
                    "fundraising", "寄付金",
                    "기부금"

            )) {

                continue;
            }

            int score = 1;

            if (containsAny(

                    before,

                    "獎學金金額", "補助金額",
                    "發放金額", "給付金額",

                    "scholarship amount",
                    "award amount", "stipend",

                    "支給額", "給付額",

                    "장학금 금액", "지급액"

            )) {

                score += 5;
            }

            String period =
                    detectPeriod(before, after);

            if (!period.isEmpty()) {

                score += 3;
            }

            // 優先保留完整金額區間

            if (Pattern.compile(RANGE, FLAGS)
                    .matcher(money).find()) {

                score += 2;
            }

            if (containsAny(

                    before,

                    "學費約", "生活費約",
                    "留學費用",

                    "tuition cost",
                    "tuition fee",
                    "living costs",

                    "学費", "授業料",
                    "등록금", "학비"

            )) {

                score -= 4;
            }

            // 不將弱相關的數字直接當成獎學金

            if (score < 3) {

                continue;
            }

            String candidate =
                    money + period;

            if (score > bestScore) {

                bestScore = score;

                bestAmount = candidate;

                bestCandidates.clear();

                bestCandidates.add(candidate);

            } else if (score == bestScore) {

                bestCandidates.add(candidate);
            }
        }

        // 多個同樣可信但不同的金額
        // 無法確認時不任意選擇其中一個

        if (bestCandidates.size() > 1) {

            return UNKNOWN;
        }

        return bestAmount;
    }

    public String extractAmount(
            String title,
            String text,
            String url) {

        if (isScholarshipListingPage(
                title, text, url)) {

            return UNKNOWN;
        }

        return extractAmount(text);
    }

    // ==========================================
    // 9. 判斷金額發放週期
    // ==========================================

    private String detectPeriod(
            String before,
            String after) {

        String nearBefore =
                before.substring(
                        Math.max(
                                0,
                                before.length() - 24
                        )
                );

        String nearAfter =
                after.substring(
                        0,
                        Math.min(after.length(), 24)
                );

        String context =
                nearBefore + " " + nearAfter;

        if (containsAny(

                context,

                "每月", "月額", "月給",
                "per month", "monthly",
                "/month", "/mo",
                "毎月", "月々",
                "매월", "월별", "월액", "월 "

        )) {

            return "（每月）";
        }

        if (containsAny(

                context,

                "每年", "年額",
                "per year", "annually",
                "annual", "/year",
                "毎年", "매년", "연간"

        )) {

            return "（每年）";
        }

        if (containsAny(

                context,

                "每學期", "per semester",
                "学期ごと", "학기당"

        )) {

            return "（每學期）";
        }

        if (containsAny(

                context,

                "一次性", "one-time",
                "lump sum", "一時金", "일시금"

        )) {

            return "（一次性）";
        }

        return "";
    }

    private boolean isPeopleCount(
            String text,
            int amountEnd) {

        String following =
                text.substring(

                        amountEnd,

                        Math.min(
                                text.length(),
                                amountEnd + 24
                        )

                ).stripLeading();

        return following.matches(

                "(?is)^(?:名|位|人|명|" +
                "students?\\b|people\\b).*"
        );
    }

    // ==========================================
    // 10. 判斷是否為獎學金列表
    // ==========================================

    boolean isScholarshipListingPage(
            String title,
            String text,
            String url) {

        if (isTaggedNewsListing(url)) {

            return true;
        }

        String safeTitle =
                normalize(title);

        String safeText =
                normalize(text);

        boolean genericTitle =
                GENERIC_TITLE_PATTERN
                        .matcher(safeTitle)
                        .matches();

        boolean scholarshipGuideTitle =

                containsAny(

                        safeTitle,

                        "獎學金", "獎助學金",
                        "助學金", "scholarship",
                        "奨学金", "장학금"

                )

                && containsAny(

                        safeTitle,

                        "指南", "懶人包", "總整理",
                        "一覽", "overview", "roundup",
                        "概要", "一覧", "總覽",
                        "총정리"

                );

        boolean hasListingSections =
                containsAny(

                        safeText,

                        "獎學金公告",
                        "校內外獎學金",
                        "獎助學金(含辦法與表單)"

                );

        boolean noSpecificTitle =
                !containsAny(

                        safeTitle,

                        "獎學金", "獎助學金",
                        "助學金", "scholarship",
                        "奨学金", "장학금",
                        "申請", "截止"

                );

        // JASSO 官方頁面同時介紹不同方案
        // 避免將兩種方案的資格與金額混合

        boolean multipleJassoPrograms =

                containsAny(

                        safeText,

                        "monbukagakusho honors scholarship",
                        "文部科学省外国人留学生学習奨励費",
                        "文部科學省外國人留學生學習獎勵費"

                )

                && containsAny(

                        safeText,

                        "student exchange support program",
                        "海外留学支援制度(協定受入)",
                        "海外留學支援制度"

                );

        return genericTitle
                || scholarshipGuideTitle
                || multipleJassoPrograms
                || (noSpecificTitle && hasListingSections);
    }

    private boolean isTaggedNewsListing(String url) {

        if (url == null || url.isBlank()) {

            return false;
        }

        try {

            URI uri = URI.create(url);

            String path = uri.getPath();

            String query = uri.getRawQuery();

            if (path != null && containsAny(

                    path,

                    "/tag/", "/tags/",
                    "/category/", "/hashtag/"

            )) {

                return true;
            }

            return path != null
                    && path.matches("(?i).*/news/?")
                    && query != null
                    && query.toLowerCase(Locale.ROOT)
                            .contains("tags%5b%5d=");

        } catch (IllegalArgumentException e) {

            return false;
        }
    }

    // ==========================================
    // 11. 避免文字截斷
    // ==========================================

    private String shortenText(
            String text,
            int maxLength) {

        text = normalize(text)
                .replaceAll("\\s+", " ")
                .trim();

        if (text.length() <= maxLength) {

            return text;
        }

        String shortened =
                text.substring(0, maxLength);

        int sentenceEnd = Math.max(

                shortened.lastIndexOf('。'),

                Math.max(

                        shortened.lastIndexOf(". "),

                        shortened.lastIndexOf('；')
                )
        );

        // 優先在完整句子後停止

        if (sentenceEnd >= maxLength / 2) {

            return shortened.substring(
                    0, sentenceEnd + 1
            ).trim();
        }

        // 英文優先在單字之間停止

        int space =
                shortened.lastIndexOf(' ');

        if (space >= maxLength * 0.8) {

            shortened =
                    shortened.substring(0, space);
        }

        return shortened.trim() + "…";
    }

    // ==========================================
    // 12. 共用工具
    // ==========================================

    private String normalize(String text) {

        if (text == null) {

            return "";
        }

        return Normalizer.normalize(
                text, Normalizer.Form.NFKC
        )
        .replace('\u00A0', ' ')
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .trim();
    }

    private boolean containsAny(
            String text,
            String... keywords) {

        if (text == null) {

            return false;
        }

        String lowerText =
                text.toLowerCase(Locale.ROOT);

        for (String keyword : keywords) {

            if (lowerText.contains(
                    keyword.toLowerCase(Locale.ROOT))) {

                return true;
            }
        }

        return false;
    }
}
