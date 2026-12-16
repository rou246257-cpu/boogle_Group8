
package boogle;

import java.net.URI;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Scorer {

    // ==========================================
    // 1. 評分參數
    // ==========================================

    private static final double TITLE_WEIGHT = 5;
    private static final double ELIGIBILITY_WEIGHT = 3;
    private static final double PURPOSE_WEIGHT = 2;
    private static final double BODY_WEIGHT = 1;

    private static final double LENGTH_B = 0.5;
    private static final double R_REFERENCE = 30;

    private static final int SECTION_LENGTH = 200;

    // 限制各區域的關鍵字重複加分次數

    private static final int MAX_TITLE_COUNT = 2;
    private static final int MAX_SECTION_COUNT = 3;
    private static final int MAX_BODY_COUNT = 10;

    // ==========================================
    // 2. 五因素總分
    // ==========================================

    public double calculateScore(
            Scholarship scholarship,
            String keyword) {

        return calculateScore(
                scholarship,
                keyword,
                scholarship.getContentLength()
        );
    }

    public double calculateScore(
            Scholarship scholarship,
            String keyword,
            double avgLength) {

        double T = calculateTopic(scholarship);

        double R = calculateRelevance(
                scholarship,
                keyword,
                avgLength
        );

        double V = calculateValidity(scholarship);

        double C = calculateCredibility(scholarship);

        double Q = calculateQuality(scholarship);

        // 保留期中報告的五因素公式

        double score = T * R * V * C * Q;

        scholarship.setFactorScores(T, R, V, C, Q);

        scholarship.setScore(score);

        return score;
    }

    // ==========================================
    // 3. 排名規則
    // ==========================================

    Comparator<Scholarship> rankingComparator(
            String keyword) {

        return (left, right) -> {

            boolean leftMatchesSchool =
                    matchesRequestedSchool(left, keyword);

            boolean rightMatchesSchool =
                    matchesRequestedSchool(right, keyword);

            // 保留指定學校優先的設計

            if (leftMatchesSchool != rightMatchesSchool) {

                return leftMatchesSchool ? -1 : 1;
            }

            // 比較五因素總分

            int byScore = Double.compare(
                    right.getScore(),
                    left.getScore()
            );

            if (byScore != 0) {

                return byScore;
            }

            // 分數相同時，可信度高的優先

            int byCredibility = Double.compare(
                    right.getCredibilityScore(),
                    left.getCredibilityScore()
            );

            if (byCredibility != 0) {

                return byCredibility;
            }

            // 固定排序，避免平行搜尋造成同分順序變動

            return safe(left.getUrl()).compareTo(
                    safe(right.getUrl())
            );
        };
    }

    boolean matchesRequestedSchool(
            Scholarship scholarship,
            String keyword) {

        if (scholarship == null
                || keyword == null
                || keyword.isBlank()) {

            return false;
        }

        String[] aliases =
                getSchoolAliases(normalize(keyword));

        return aliases.length > 0
                && (
                    containsAny(
                            scholarship.getTitle(),
                            aliases
                    )
                    || containsAny(
                            scholarship.getUrl(),
                            aliases
                    )
                );
    }

    boolean matchesSearchQuery(
            Scholarship scholarship,
            String keyword,
            String pageText) {

        if (scholarship == null
                || keyword == null
                || keyword.isBlank()) {

            return false;
        }

        String query = normalize(keyword);

        String content = normalize(
                safe(scholarship.getTitle()) + " " +
                safe(scholarship.getUrl()) + " " +
                safe(pageText)
        );

        List<String> terms =
                splitKeywords(query);

        if (terms.isEmpty()) {

            return false;
        }

        String[] aliases = getSchoolAliases(query);

        // 指定學校時支援中英文校名及別名

        if (aliases.length > 0) {

            if (!containsAny(content, aliases)) {

                return false;
            }

            for (String term : terms) {

                if (isScholarshipWord(term)) {

                    if (!containsAny(
                            content,
                            SCHOLARSHIP_FEATURE_WORDS)) {

                        return false;
                    }

                } else if (!isSchoolKeyword(term)
                        && !containsAny(term, aliases)
                        && !containsAny(query,
                            "national chengchi university",
                            "national taiwan university",
                            "national tsing hua university",
                            "national cheng kung university")
                        && !containsTerm(content, term)) {

                    return false;
                }
            }

            return true;
        }

        // 一般查詢必須符合所有主要關鍵字

        for (String term : terms) {

            if (isScholarshipWord(term)) {

                // 支援不同語言的獎學金用詞

                if (!containsAny(
                        content,
                        SCHOLARSHIP_FEATURE_WORDS)) {

                    return false;
                }

            } else if (!containsTerm(content, term)) {

                return false;
            }
        }

        return true;
    }

    // ==========================================
    // 4. T：主題相關性
    // ==========================================

    private static final String[]
            SCHOLARSHIP_FEATURE_WORDS = {

            "獎學金", "獎助學金", "助學金",
            "奖学金", "助学金",

            "scholarship", "scholarships",
            "financial aid", "fellowship",
            "student grant", "bursary",

            "奨学金", "学習奨励費",
            "留学支援制度",

            "장학금", "장학생"
    };

    private static final String[]
            APPLY_FEATURE_WORDS = {

            // 中文

            "申請資格", "申請期間", "申請時間",
            "申請日期", "申請方式", "申請辦法",
            "申請文件", "檢附文件", "應繳文件",
            "繳交文件", "獎助金額", "獎學金額",
            "補助金額", "名額", "截止日期",
            "報名時間", "簡章", "開放申請",
            "甄選", "徵選", "申請表",
            "申請對象", "申請條件", "申請期限",
            "獎學金金額", "申請流程",

            // 英文

            "eligibility", "eligible applicants",
            "deadline", "how to apply",
            "required documents",
            "application period",
            "application form",
            "application requirements",
            "application procedure",
            "scholarship amount",
            "monthly stipend",
            "selection criteria",
            "application deadline",

            // 日文

            "応募資格", "応募条件",
            "募集要項", "締切",
            "応募期間", "申請期間",
            "申請方法", "応募方法",
            "応募書類", "提出書類",
            "必要書類", "支給額",
            "給付額", "月額",
            "対象者", "申込方法",

            // 韓文

            "신청 자격", "지원 자격",
            "지원 조건", "신청 기간",
            "접수 기간", "신청 방법",
            "지원 방법", "제출 서류",
            "필요 서류", "지원 금액",
            "장학금 금액", "모집 요강",
            "모집 기간", "신청 마감",
            "접수 마감"
    };

    private static final String[]
            RESULT_FEATURE_WORDS = {

            "得獎名單", "錄取名單",
            "獲獎名單", "受獎名單",
            "榮獲", "頒獎典禮",

            "award recipients",
            "list of recipients",
            "scholarship winners",
            "award ceremony",
            "selection results",
            "successful applicants",

            "採用者一覧", "合格者一覧",
            "受賞者一覧", "授賞式",
            "採用結果", "選考結果",

            "합격자 명단", "선발 결과",
            "수상자 명단", "시상식"
    };

    private static final String[]
            ARTICLE_TITLE_WORDS = {

            "淺談", "全解析", "怎麼選",
            "攻略", "懶人包", "有什麼",
            "有哪些", "電子報", "指南",

            "guide", "tips for",
            "everything you need to know",

            "ガイド", "体験談", "まとめ",

            "가이드", "꿀팁",
            "후기", "총정리", "비결"
    };

    public double calculateTopic(
            Scholarship scholarship) {

        String title =
                normalize(scholarship.getTitle());

        String content =
                normalize(scholarship.getContentText());

        if (content.isEmpty()) {

            content = normalize(
                    scholarship.getDescription()
            );
        }

        double titleTopic =
                calculateTitleTopic(scholarship);

        int applyCount = countDistinct(
                content,
                APPLY_FEATURE_WORDS
        );

        double topic;

        if (applyCount >= 3) {

            topic = 1.0;

        } else if (applyCount >= 1) {

            topic = 0.7;

        } else {

            topic = titleTopic;
        }

        // 獎學金列表仍然有參考價值

        if (scholarship.isListingPage()) {

            topic = Math.max(topic, 0.65);
        }

        // 搜尋摘要可參考標題

        if (scholarship.isFromSnippet()) {

            topic = Math.max(topic, titleTopic);
        }

        // 錄取名單不是新的申請機會

        if (containsAny(
                title,
                RESULT_FEATURE_WORDS)) {

            topic = Math.min(topic, 0.25);
        }

        // 民間攻略、介紹文章降低主題分數
        // 官方申請指南不套用相同限制

        if (containsAny(
                title,
                ARTICLE_TITLE_WORDS)
                && calculateCredibility(scholarship)
                        < 0.9) {

            topic = Math.min(topic, 0.65);
        }

        // 捐款、心得等低價值內容

        if (titleTopic < 0.5) {

            topic = Math.min(topic, titleTopic);
        }

        return clamp(topic, 0.0, 1.0);
    }

    private double calculateTitleTopic(
            Scholarship scholarship) {

        String title =
                normalize(scholarship.getTitle());

        String description =
                normalize(scholarship.getDescription());

        // 捐贈新聞

        if (containsAny(
                title,
                "捐贈", "捐款", "募款",
                "獲捐", "善款",
                "donation", "fundraising",
                "寄付", "기부")

                && !containsAny(
                        title,
                        "申請", "申辦",
                        "application", "apply",
                        "応募", "募集", "신청")) {

            return 0.2;
        }

        // 個人經驗分享

        if (containsAny(
                title,
                "經驗談", "經驗分享",
                "心得", "申請經驗",
                "my experience",
                "personal experience",
                "体験談", "후기")) {

            return 0.3;
        }

        // 正式申請公告

        if (containsAny(
                title,

                "獎學金一覽",
                "獎學金列表",
                "獎學金申請",
                "獎學金公告",
                "獎學金資訊",
                "獎助學金申請",
                "獎助學金辦法",
                "校內獎學金",

                "scholarship application",
                "scholarship opportunities",
                "scholarship announcement",

                "奨学金募集",
                "奨学金一覧",
                "奨学金情報",
                "奨学金申請",
                "奨学金の募集",
                "奨学金の申請",

                "장학금 신청",
                "장학금 모집",
                "장학금 안내",
                "장학생 모집",
                "장학금 공고")) {

            return 1.0;
        }

        if (containsAny(
                title,
                SCHOLARSHIP_FEATURE_WORDS)) {

            return 0.9;
        }

        if (containsAny(
                description,
                SCHOLARSHIP_FEATURE_WORDS)) {

            return 0.7;
        }

        if (containsAny(
                description,
                "補助", "grant",
                "financial support",
                "経済援助", "給付金",
                "지원금", "학비 지원")) {

            return 0.5;
        }

        return 0.3;
    }

    // ==========================================
    // 5. R：搜尋關鍵字相關性
    // ==========================================

    private static final String[]
            ELIGIBILITY_LABELS = {

            "申請資格", "申請對象",
            "補助對象", "獎助對象",
            "資格條件",

            "eligibility",
            "eligible applicants",
            "selection criteria",
            "application requirements",

            "応募資格", "応募条件",
            "対象者", "申請資格",

            "신청 자격", "지원 자격",
            "지원 조건", "지원 대상"
    };

    private static final String[]
            PURPOSE_LABELS = {

            "設置目的", "獎助目的",
            "設立宗旨", "宗旨", "目的",

            "purpose", "objective",
            "aim of the scholarship",

            "制度の目的",
            "奨学金の目的", "趣旨",

            "지원 목적",
            "장학금 목적", "사업 목적"
    };

    public double calculateRelevance(
            Scholarship scholarship,
            String keyword) {

        return calculateRelevance(
                scholarship,
                keyword,
                scholarship.getContentLength()
        );
    }

    public double calculateRelevance(
            Scholarship scholarship,
            String keyword,
            double avgLength) {

        if (keyword == null || keyword.isBlank()) {

            return 0.5;
        }

        String title =
                normalize(scholarship.getTitle());

        String url =
                normalize(scholarship.getUrl());

        String content =
                normalize(scholarship.getContentText());

        if (content.isEmpty()) {

            content = normalize(
                    scholarship.getDescription()
            );
        }

        String query = normalize(keyword);

        String[] schoolAliases =
                getSchoolAliases(query);

        boolean targetInTitle =
                containsAny(title, schoolAliases);

        boolean targetInContent =
                containsAny(content, schoolAliases);

        boolean targetInUrl =
                containsAny(url, schoolAliases);

        if (schoolAliases.length > 0
                && !targetInTitle
                && !targetInContent
                && !targetInUrl) {

            return 0.05;
        }

        List<String> words = new ArrayList<>();

        for (String word : splitKeywords(query)) {

            if (!isScholarshipWord(word)) {

                words.add(word);
            }
        }

        if (words.isEmpty()) {

            return 0.5;
        }

        String eligibility = findSection(
                content,
                ELIGIBILITY_LABELS
        );

        String purpose = findSection(
                content,
                PURPOSE_LABELS
        );

        double lengthFactor = 1.0;

        int length = content.length();

        if (avgLength > 0 && length > 0) {

            lengthFactor =
                    (1 - LENGTH_B)
                    + LENGTH_B * (length / avgLength);

            // 避免極短或極長文章造成過度修正

            lengthFactor = clamp(
                    lengthFactor,
                    0.75,
                    2.0
            );
        }

        double total = 0.0;

        int matchedTerms = 0;

        for (String word : words) {

            // 學校名稱及別名計分

            if (schoolAliases.length > 0
                    && (isSchoolKeyword(word)
                        || containsAny(word, schoolAliases))) {

                if (targetInTitle) {

                    total += TITLE_WEIGHT;
                    matchedTerms++;

                } else if (targetInUrl) {

                    total += ELIGIBILITY_WEIGHT;
                    matchedTerms++;

                } else if (targetInContent) {

                    total += BODY_WEIGHT;
                    matchedTerms++;
                }

                continue;
            }

            int titleCount =
                    countOccurrences(title, word);

            int eligibilityCount =
                    countOccurrences(eligibility, word);

            int purposeCount =
                    countOccurrences(purpose, word);

            int bodyCount =
                    countOccurrences(content, word)
                    - eligibilityCount
                    - purposeCount;

            if (!title.isEmpty()
                    && content.contains(title)) {

                bodyCount -= titleCount;
            }

            bodyCount = Math.max(0, bodyCount);

            boolean found =
                    titleCount > 0
                    || eligibilityCount > 0
                    || purposeCount > 0
                    || bodyCount > 0
                    || containsTerm(url, word);

            if (found) {

                matchedTerms++;
            }

            // 限制重複關鍵字的加分次數

            titleCount = Math.min(
                    titleCount,
                    MAX_TITLE_COUNT
            );

            eligibilityCount = Math.min(
                    eligibilityCount,
                    MAX_SECTION_COUNT
            );

            purposeCount = Math.min(
                    purposeCount,
                    MAX_SECTION_COUNT
            );

            bodyCount = Math.min(
                    bodyCount,
                    MAX_BODY_COUNT
            );

            total += TITLE_WEIGHT * titleCount
                    + ELIGIBILITY_WEIGHT * eligibilityCount
                    + PURPOSE_WEIGHT * purposeCount
                    + BODY_WEIGHT * bodyCount / lengthFactor;

            // 網址符合關鍵字時給予少量加分

            if (containsTerm(url, word)) {

                total += 1.0;
            }
        }

        // 保留原本的對數加權公式

        double relevance =
                Math.log(1 + total)
                / Math.log(1 + R_REFERENCE);

        // 關鍵字覆蓋率

        double coverage =
                (double) matchedTerms / words.size();

        relevance *= coverage;

        // 避免關鍵字堆疊造成分數過高

        relevance = clamp(
                relevance,
                0.0,
                1.0
        );

        // 特定獎學金名稱應與主要主題一致

        String[] programs = {

                "jasso", "mext", "gks",
                "fulbright", "chevening",
                "erasmus"
        };

        for (String program : programs) {

            if (containsTerm(query, program)
                    && !containsTerm(title, program)
                    && !containsTerm(url, program)) {

                relevance *= 0.65;
            }
        }

        // 其他學校的頁面降低相關性

        if (schoolAliases.length > 0
                && title.contains("大學")
                && !targetInTitle
                && !targetInUrl) {

            relevance = Math.min(
                    relevance,
                    0.2
            );
        }

        return clamp(relevance, 0.0, 1.0);
    }

    private String findSection(
            String content,
            String[] labels) {

        for (String label : labels) {

            int index = content.indexOf(label);

            if (index >= 0) {

                int end = Math.min(
                        content.length(),
                        index + label.length()
                                + SECTION_LENGTH
                );

                return content.substring(
                        index,
                        end
                );
            }
        }

        return "";
    }

    // 計算關鍵字出現次數
    // 英文使用單字邊界，避免部分字串誤判

    private int countOccurrences(
            String text,
            String word) {

        if (text == null || text.isEmpty()
                || word == null || word.isEmpty()) {

            return 0;
        }

        if (word.matches("[a-z0-9]+")) {

            Matcher matcher = Pattern.compile(
                    "(?<![a-z0-9])"
                    + Pattern.quote(word)
                    + "(?![a-z0-9])"
            ).matcher(text);

            int count = 0;

            while (matcher.find()) {

                count++;
            }

            return count;
        }

        int count = 0;

        int index = text.indexOf(word);

        while (index >= 0) {

            count++;

            index = text.indexOf(
                    word,
                    index + word.length()
            );
        }

        return count;
    }

    private boolean containsTerm(
            String text,
            String word) {

        return countOccurrences(
                normalize(text),
                normalize(word)
        ) > 0;
    }

    private boolean isScholarshipWord(
            String word) {

        return word.equals("獎學金")
                || word.equals("獎助學金")
                || word.equals("助學金")
                || word.equals("奖学金")
                || word.equals("助学金")
                || word.equals("奨学金")
                || word.equals("장학금")
                || word.equals("scholarship")
                || word.equals("scholarships");
    }

    private List<String> splitKeywords(
            String keyword) {

        String normalized = normalize(keyword)

                .replaceAll(
                        "(獎助學金|獎學金|助學金|"
                        + "奖学金|助学金|奨学金|장학금)",
                        " $1 "
                )

                .replaceAll(
                        "[^\\p{L}\\p{N}\\s]",
                        " "
                );

        Set<String> unique =
                new LinkedHashSet<>();

        for (String part
                : normalized.split("\\s+")) {

            if (!part.isBlank()) {

                unique.add(part);
            }
        }

        return new ArrayList<>(unique);
    }

    // ==========================================
    // 6. 學校名稱及別名辨識
    // ==========================================

    private String[] getSchoolAliases(
            String query) {

        if (containsAny(
                query,
                "政治大學", "政大",
                "national chengchi university",
                "nccu.edu.tw")) {

            return new String[] {

                    "政治大學", "政大",
                    "nccu.edu.tw",
                    "nccudf.org.tw",
                    "chengchi"
            };
        }

        if (containsAny(
                query,
                "臺灣大學", "台灣大學",
                "台大", "臺大",
                "national taiwan university",
                "ntu.edu.tw")) {

            return new String[] {

                    "臺灣大學", "台灣大學",
                    "台大", "臺大",
                    "ntu.edu.tw",
                    "national taiwan university"
            };
        }

        if (containsAny(
                query,
                "清華大學", "清大",
                "national tsing hua university",
                "nthu.edu.tw")) {

            return new String[] {

                    "清華大學", "清大",
                    "nthu.edu.tw",
                    "national tsing hua university"
            };
        }

        if (containsAny(
                query,
                "成功大學", "成大",
                "national cheng kung university",
                "ncku.edu.tw")) {

            return new String[] {

                    "成功大學", "成大",
                    "ncku.edu.tw",
                    "national cheng kung university"
            };
        }

        if (containsAny(
                query,
                "東吳大學", "東吳",
                "scu.edu.tw")) {

            return new String[] {

                    "東吳大學", "東吳",
                    "scu.edu.tw"
            };
        }

        Pattern pattern = Pattern.compile(
                "([\\p{IsHan}]{2,12}(?:大學|學院))"
        );

        Matcher matcher = pattern.matcher(query);

        if (matcher.find()) {

            return new String[] {

                    matcher.group(1)
            };
        }

        // 保留 NCCU、NTU 等縮寫的歧義
        // 不直接指定成單一國家的學校

        return new String[0];
    }

    private boolean isSchoolKeyword(
            String word) {

        return containsAny(
                word,
                "大學", "學院",
                "政大", "台大", "臺大",
                "清大", "成大", "東吳"
        );
    }

    // ==========================================
    // 7. V：申請時效性
    // ==========================================

    public double calculateValidity(
            Scholarship scholarship) {

        String deadline =
                safe(scholarship.getDeadline());

        // 已截止的獎學金降低排名

        if (deadline.contains("已截止")) {

            return 0.15;
        }

        LocalDate date = parseDeadline(deadline);

        if (date != null) {

            if (date.isBefore(LocalDate.now())) {

                return 0.15;
            }

            return 1.0;
        }

        // 抓不到截止日時，改用頁面上最新的完整日期當證據：
        // 最新日期都已經過了，代表這一輪申請多半已經結束

        LocalDate latestDate =
                latestEvidenceDate(scholarship);

        if (latestDate != null) {

            return validityByAge(
                    evidenceAge(latestDate)
            );
        }

        // 頁面上沒有完整日期時，使用標題及網址的年份

        int year = latestYear(
                safe(scholarship.getTitle()) + " "
                + safe(scholarship.getUrl())
        );

        if (year == 0) {

            // 找不到年份時，參考明確的發布日期

            year = publishedYear(
                    scholarship.getContentText()
            );
        }

        if (year > 0) {

            int currentYear =
                    LocalDate.now().getYear();

            return validityByAge(currentYear - year);
        }

        // 未知期限不等於仍可申請

        return 0.70;
    }

    // 依資料年齡給分（V 的數值維持原本的設計）

    private double validityByAge(int age) {

        if (age <= 0) {

            return 0.85;
        }

        if (age == 1) {

            return 0.65;
        }

        if (age == 2) {

            return 0.40;
        }

        if (age <= 4) {

            return 0.25;
        }

        // 五年以上的舊資料

        return 0.10;
    }

    // 最新日期在這段天數內，視為仍在本輪申請期間
    // （剛發布的公告，截止日可能只是沒抓到）

    private static final int RECENT_DATE_GRACE_DAYS = 30;

    // 把最新日期換算成資料年齡：
    // 未來或最近 30 天內 → 0（本輪）
    // 已過去 → 至少 1，之後每滿 365 天再加 1

    private int evidenceAge(LocalDate latestDate) {

        LocalDate today = LocalDate.now();

        if (!latestDate.isBefore(
                today.minusDays(RECENT_DATE_GRACE_DAYS))) {

            return 0;
        }

        long days = ChronoUnit.DAYS.between(
                latestDate,
                today
        );

        return 1 + (int) (days / 365);
    }

    // 收集頁面上最新的日期證據

    private LocalDate latestEvidenceDate(
            Scholarship scholarship) {

        String content =
                safe(scholarship.getContentText());

        if (content.isBlank()) {

            content = safe(scholarship.getDescription());
        }

        LocalDate latest =
                ScholarshipExtractor.findLatestPageDate(
                        safe(scholarship.getTitle()) + "\n"
                        + safe(scholarship.getUrl()) + "\n"
                        + content
                );

        if (latest == null) {

            return null;
        }

        // 標題或網址寫了較新的年度（例如「2027 年度」），
        // 代表是新一輪的申請，以該年度開始日計算

        int titleYear = latestYear(
                safe(scholarship.getTitle()) + " "
                + safe(scholarship.getUrl())
        );

        if (titleYear > 0) {

            LocalDate yearStart =
                    LocalDate.of(titleYear, 1, 1);

            if (yearStart.isAfter(latest)) {

                latest = yearStart;
            }
        }

        return latest;
    }

    private LocalDate parseDeadline(
            String deadline) {

        if (deadline == null
                || deadline.isBlank()
                || deadline.contains("年份未確認")) {

            return null;
        }

        Pattern pattern = Pattern.compile(

                "(?<!\\d)(20\\d{2}|1\\d{2})"
                + "\\s*[年년/.-]\\s*"
                + "(\\d{1,2})"
                + "\\s*[月월/.-]\\s*"
                + "(\\d{1,2})(?!\\d)"
        );

        Matcher matcher =
                pattern.matcher(deadline);

        if (matcher.find()) {

            try {

                int year = Integer.parseInt(
                        matcher.group(1)
                );

                int month = Integer.parseInt(
                        matcher.group(2)
                );

                int day = Integer.parseInt(
                        matcher.group(3)
                );

                if (year < 1911) {

                    year += 1911;
                }

                return LocalDate.of(
                        year,
                        month,
                        day
                );

            } catch (Exception e) {

                return null;
            }
        }

        return null;
    }

    private int latestYear(String text) {

        int latest = 0;

        int maxYear =
                LocalDate.now().getYear() + 2;

        Matcher western = Pattern.compile(
                "(?<!\\d)(20\\d{2})(?!\\d)"
        ).matcher(safe(text));

        while (western.find()) {

            int year = Integer.parseInt(
                    western.group(1)
            );

            if (year <= maxYear) {

                latest = Math.max(latest, year);
            }
        }

        Matcher roc = Pattern.compile(

                "(?<!\\d)(1[0-4]\\d)\\s*"
                + "(?:學年度|年度|年)"

        ).matcher(safe(text));

        while (roc.find()) {

            int year = Integer.parseInt(
                    roc.group(1)
            ) + 1911;

            if (year <= maxYear) {

                latest = Math.max(latest, year);
            }
        }

        return latest;
    }

    private int publishedYear(String text) {

        String content = normalize(text);

        // 只檢查文件前 800 字，避免誤抓歷史年份
        content = content.substring(
                0, Math.min(content.length(), 800)
        );

        String months =
                "january|february|march|april|may|june|"
                + "july|august|september|october|november|december|"
                + "jan|feb|mar|apr|jun|jul|aug|sep|sept|oct|nov|dec";

        String[] patterns = {

                // 明確的發布或更新日期
                "(?:published|updated|as of|"
                + "發布日期|發佈日期|更新日期|"
                + "公開日|更新日|게시일|수정일)"
                + "[^\\n]{0,45}?(20\\d{2})",

                // 英文月份與年份，例如 February 2015
                "\\b(?:" + months + ")\\.?\\s*,?\\s+"
                + "(20\\d{2})\\b",

                // 英文完整日期，例如 October 3, 2026
                "\\b(?:" + months + ")\\.?\\s+"
                + "\\d{1,2}\\s*,?\\s+(20\\d{2})\\b",

                // 中文、日文及韓文年度公告
                "(?<!\\d)(20\\d{2})\\s*"
                + "(?:學年度|学年度|年度|학년도|년도)"
                + "\\s*(?:獎學金|申請|招生|募集|奨学金|"
                + "장학금|모집)"
        };

        for (String pattern : patterns) {

            Matcher matcher = Pattern.compile(pattern)
                    .matcher(content);

            while (matcher.find()) {

                int year = Integer.parseInt(
                        matcher.group(1)
                );

                if (year <= LocalDate.now().getYear() + 2) {

                    return year;
                }
            }
        }

        // 民國學年度轉換為西元年份
        Matcher roc = Pattern.compile(
                "(?<!\\d)(1[0-4]\\d)\\s*"
                + "(?:學年度|年度)\\s*"
                + "(?:獎學金|獎助學金|申請|招生)"
        ).matcher(content);

        if (roc.find()) {

            int year = Integer.parseInt(
                    roc.group(1)
            ) + 1911;

            if (year <= LocalDate.now().getYear() + 2) {

                return year;
            }
        }

        return 0;
    }


    // ==========================================
    // 8. C：來源可信度
    // ==========================================

    private static final String[]
            PRIMARY_OFFICIAL_DOMAINS = {

            "jasso.go.jp",
            "studyinjapan.go.jp",
            "mext.go.jp",

            "studyinkorea.go.kr",
            "niied.go.kr",

            "scholarship.moe.gov.tw",
            "moe.gov.tw",

            "educationusa.state.gov",
            "studentaid.gov",

            "chevening.org",
            "fulbright.org.tw",
            "fulbrightprogram.org",

            "europa.eu",
            "roc-taiwan.org",
            "korea.kr"
    };

    private static final String[]
            OFFICIAL_DOMAINS = {

            "gov.tw", "edu.tw",

            "go.jp", "ac.jp",

            "go.kr", "ac.kr",

            "gov", "edu",

            "gov.uk", "ac.uk",

            "gov.au", "edu.au",

            "gov.hk", "edu.hk",

            "gov.sg", "edu.sg",

            "gov.my", "edu.my",

            "gov.cn", "edu.cn",

            "govt.nz", "ac.nz"
    };

    private static final String[]
            SOCIAL_DOMAINS = {

            "facebook.com",
            "threads.com",
            "threads.net",
            "instagram.com",
            "reddit.com",
            "wikipedia.org",
            "namu.wiki",
            "tiktok.com",
            "x.com",
            "twitter.com"
    };

    private static final String[]
            BLOG_DOMAINS = {

            "medium.com",
            "note.com",
            "vocus.cc",
            "blog.naver.com",
            "pixnet.net",
            "blogspot.com"
    };

    public double calculateCredibility(
            Scholarship scholarship) {

        try {

            URI uri = URI.create(
                    safe(scholarship.getUrl())
            );

            String host = uri.getHost();

            if (host == null) {

                return 0.4;
            }

            host = host.toLowerCase(Locale.ROOT);

            // 官方獎學金機構

            for (String domain
                    : PRIMARY_OFFICIAL_DOMAINS) {

                if (matchesDomain(host, domain)) {

                    return 1.0;
                }
            }

            // 政府與教育機構

            for (String domain : OFFICIAL_DOMAINS) {

                if (matchesDomain(host, domain)) {

                    return 0.95;
                }
            }

            // 社群媒體及開放式百科

            for (String domain : SOCIAL_DOMAINS) {

                if (matchesDomain(host, domain)) {

                    return 0.35;
                }
            }

            // 個人部落格及內容分享平台

            for (String domain : BLOG_DOMAINS) {

                if (matchesDomain(host, domain)) {

                    return 0.45;
                }
            }

            // 一般民間網站

            return 0.60;

        } catch (Exception e) {

            return 0.4;
        }
    }

    private boolean matchesDomain(
            String host,
            String domain) {

        return host.equals(domain)
                || host.endsWith("." + domain);
    }

    // ==========================================
    // 9. Q：資訊完整度
    // ==========================================

    public double calculateQuality(
            Scholarship scholarship) {

        int count = 0;

        if (available(
                scholarship.getDescription())) {

            count++;
        }

        // 必須具有完整日期才給截止日期加分

        if (parseDeadline(
                scholarship.getDeadline()) != null) {

            count++;
        }

        // 避免明顯無效的申請資格加分

        if (validEligibility(
                scholarship.getEligibility())) {

            count++;
        }

        if (validAmount(
                scholarship.getAmount())) {

            count++;
        }

        // 保留原本的完整度公式

        double quality =
                0.75 + 0.25 * count / 4.0;

        // 搜尋摘要的資料完整性較不確定

        if (scholarship.isFromSnippet()) {

            quality *= 0.95;
        }

        return clamp(
                quality,
                0.0,
                1.0
        );
    }

    private boolean validEligibility(
            String value) {

        if (!available(value)) {

            return false;
        }

        String text = normalize(value);

        // 排除明顯從標題或目錄開始的文字

        if (text.startsWith(",")
                || text.startsWith(")")
                || text.startsWith("・")
                || text.startsWith("and how to apply")
                || text.startsWith("amount & application")) {

            return false;
        }

        if (containsAny(
                text,
                "table of contents",
                "目次",
                "목차",
                "目錄")) {

            return false;
        }

        // 必須包含較具體的資格條件

        return containsAny(
                text,

                // 中文

                "國籍", "年齡", "成績",
                "在學", "就讀", "學歷",
                "畢業", "年級", "戶籍",
                "低收入", "學籍",

                // 英文

                "must be", "must have",
                "at least", "enrolled",
                "citizen", "nationality",
                "gpa", "aged", "degree",
                "eligible", "visa",

                // 日文

                "国籍", "年齢", "成績",
                "在学", "在籍", "卒業",
                "対象", "以上", "以下",
                "未満", "者である",

                // 韓文

                "국적", "나이", "연령",
                "성적", "학력", "재학",
                "졸업", "이상", "이하",
                "미만"
        );
    }

    private boolean validAmount(
            String value) {

        if (!available(value)) {

            return false;
        }

        String text = normalize(value);

        // 必須同時包含數字與貨幣單位

        boolean hasNumber =
                Pattern.compile("\\d")
                        .matcher(text)
                        .find();

        boolean hasCurrency =
                containsAny(
                        text,

                        "nt$", "us$", "hk$",
                        "twd", "usd", "jpy",
                        "krw", "eur", "gbp",

                        "元", "円", "원",
                        "日幣", "日圓",
                        "美元", "韓元",
                        "歐元", "英鎊",
                        "台幣", "臺幣",

                        "yen", "won",
                        "dollar", "euro",
                        "pound",

                        "¥", "₩", "€", "£", "$"
                );

        return hasNumber && hasCurrency;
    }

    // ==========================================
    // 10. 共用工具方法
    // ==========================================

    private int countDistinct(
            String text,
            String[] words) {

        int count = 0;

        for (String word : words) {

            if (text.contains(word)) {

                count++;
            }
        }

        return count;
    }

    private boolean containsAny(
            String text,
            String... keywords) {

        if (text == null || keywords == null) {

            return false;
        }

        String lowerText =
                normalize(text);

        for (String keyword : keywords) {

            if (keyword != null
                    && !keyword.isEmpty()
                    && lowerText.contains(
                            normalize(keyword))) {

                return true;
            }
        }

        return false;
    }

    private String normalize(String value) {

        return Normalizer.normalize(
                safe(value),
                Normalizer.Form.NFKC
        ).toLowerCase(Locale.ROOT).trim();
    }

    private String safe(String value) {

        return value == null ? "" : value;
    }

    private boolean available(String value) {

        return value != null
                && !value.isBlank()
                && !value.trim().equals("未提供")
                && !value.trim().equals(
                        "網站內容暫時無法讀取"
                );
    }

    private double clamp(
            double value,
            double min,
            double max) {

        return Math.max(
                min,
                Math.min(max, value)
        );
    }
}
