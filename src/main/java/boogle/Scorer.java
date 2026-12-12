
package boogle;

import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Scorer {

    // 計算五因素總分
    public double calculateScore(
            Scholarship scholarship, String keyword) {

        // 沒有提供平均字數時，視為長度剛好等於平均（不做長度修正）
        return calculateScore(
                scholarship, keyword,
                scholarship.getContentLength()
        );
    }

    // avgLength：本次搜尋所有網頁主要內容的平均字數（R 的長度修正用）
    public double calculateScore(
            Scholarship scholarship, String keyword,
            double avgLength) {

        double T = calculateTopic(scholarship);
        double R = calculateRelevance(scholarship, keyword, avgLength);
        double V = calculateValidity(scholarship);
        double C = calculateCredibility(scholarship);
        double Q = calculateQuality(scholarship);

        double score = T * R * V * C * Q;

        // 記錄分數明細，讓搜尋結果頁可以顯示
        scholarship.setFactorScores(T, R, V, C, Q);
        scholarship.setScore(score);
        return score;
    }

    Comparator<Scholarship> rankingComparator(String keyword) {
        return (left, right) -> {
            boolean leftMatchesSchool =
                    matchesRequestedSchool(left, keyword);
            boolean rightMatchesSchool =
                    matchesRequestedSchool(right, keyword);

            if (leftMatchesSchool != rightMatchesSchool) {
                return leftMatchesSchool ? -1 : 1;
            }

            return Double.compare(
                    right.getScore(),
                    left.getScore()
            );
        };
    }

    boolean matchesRequestedSchool(
            Scholarship scholarship, String keyword) {

        if (scholarship == null
                || keyword == null
                || keyword.trim().isEmpty()) {
            return false;
        }

        String[] schoolAliases =
                getSchoolAliases(keyword.trim().toLowerCase(Locale.ROOT));

        return schoolAliases.length > 0
                && (containsAny(
                            safe(scholarship.getTitle()),
                            schoolAliases
                    )
                    || containsAny(
                            safe(scholarship.getUrl()),
                            schoolAliases
                    ));
    }

    boolean matchesSearchQuery(
            Scholarship scholarship,
            String keyword,
            String pageText) {

        if (scholarship == null
                || keyword == null
                || keyword.trim().isEmpty()) {
            return false;
        }

        String query = keyword.trim()
                .toLowerCase(Locale.ROOT);

        // Keep broad results for explicit school searches; ranking promotes
        // the requested school's pages without excluding other schools.
        if (getSchoolAliases(query).length > 0) {
            return true;
        }

        List<String> terms = splitKeywords(query);
        String content = (
                safe(scholarship.getTitle()) + " " +
                safe(scholarship.getUrl()) + " " +
                safe(pageText)
        ).toLowerCase(Locale.ROOT);

        return !terms.isEmpty()
                && terms.stream().allMatch(content::contains);
    }

    // T：是否為可申請的獎學金公告（期中報告的設計）
    //   網頁內容出現 3 個以上申請類特徵詞，且沒有結果類特徵詞 → 1.0
    //   出現 1～2 個申請類特徵詞 → 0.5
    //   沒有申請類特徵詞，或是得獎名單等結果公告 → 0.1
    // 另外保留原本依標題判斷的規則作為上限（捐贈新聞、心得、懶人包等）
    public double calculateTopic(Scholarship scholarship) {

        double titleTopic = calculateTitleTopic(scholarship);

        String content = safe(scholarship.getContentText())
                .toLowerCase(Locale.ROOT);

        // 讀不到網頁內容時，只能依標題判斷
        if (content.isEmpty()) {
            return titleTopic;
        }

        int applyCount = countDistinct(content, APPLY_FEATURE_WORDS);
        boolean hasResultWord =
                countDistinct(content, RESULT_FEATURE_WORDS) > 0;

        double featureTopic;
        if (applyCount >= 3) {
            featureTopic = hasResultWord ? 0.5 : 1.0;
        } else if (applyCount >= 1) {
            featureTopic = hasResultWord ? 0.1 : 0.5;
        } else {
            featureTopic = 0.1;
        }

        // 內容來自搜尋摘要時只有一小段，特徵詞不一定出現在裡面
        // 改為同時參考標題（例如標題有「申請簡章」）
        if (scholarship.isFromSnippet()) {
            featureTopic = Math.max(featureTopic, titleTopic);
        }

        // 獎學金列表頁本身沒有申請細節，但可以連到各筆獎學金，給中間值
        if (scholarship.isListingPage()) {
            featureTopic = Math.max(featureTopic, 0.5);
        }

        // 介紹文章、懶人包：和獎學金有關，但不是公告
        String title = safe(scholarship.getTitle())
                .toLowerCase(Locale.ROOT);
        if (containsAny(title, ARTICLE_TITLE_WORDS)) {
            featureTopic = Math.min(featureTopic, 0.45);
        }

        // 原本的標題規則判斷為低價值時（捐贈新聞、心得等），以它為上限
        if (titleTopic < 0.5) {
            featureTopic = Math.min(featureTopic, titleTopic);
        }

        return featureTopic;
    }

    // 申請公告才會有的詞
    private static final String[] APPLY_FEATURE_WORDS = {
            "申請資格", "申請期間", "申請時間", "申請日期",
            "申請方式", "申請辦法", "申請文件", "檢附文件",
            "應繳文件", "繳交文件", "獎助金額", "獎學金額",
            "補助金額", "名額", "截止日期", "報名時間",
            "簡章", "開放申請", "甄選", "徵選", "申請表",
            "eligibility", "deadline", "how to apply",
            "required documents",
            "応募資格", "募集", "締切", "신청", "자격"
    };

    // 結果公告（不能申請）才會有的詞
    private static final String[] RESULT_FEATURE_WORDS = {
            "得獎名單", "錄取名單", "獲獎名單", "受獎名單",
            "榮獲", "頒獎典禮"
    };

    // 介紹文章、懶人包常見的標題用詞
    private static final String[] ARTICLE_TITLE_WORDS = {
            "淺談", "全解析", "怎麼選", "攻略", "懶人包",
            "有什麼", "有哪些", "電子報", "指南", "guide"
    };

    // 計算 words 裡有幾個不同的詞出現在 text 中
    private int countDistinct(String text, String[] words) {

        int count = 0;

        for (String word : words) {
            if (text.contains(word)) {
                count++;
            }
        }

        return count;
    }

    // 原本依標題判斷的 T（第一位組員的版本）
    private double calculateTitleTopic(Scholarship scholarship) {

        String title = safe(scholarship.getTitle())
                .toLowerCase(Locale.ROOT);

        String description = safe(scholarship.getDescription())
                .toLowerCase(Locale.ROOT);

        // 捐贈新聞不是直接的申請資訊
        if (containsAny(title,
                "捐贈", "捐款", "募款", "獲捐", "善款")) {

            if (!containsAny(title,
                    "申請", "申辦", "開放申請")) {
                return 0.2;
            }
        }

        // 個人心得、經驗分享：和獎學金有關，但不是可以申請的公告
        // 保留在結果中，但排在正式公告後面
        if (containsAny(title,
                "經驗談", "經驗分享", "心得", "申請經驗")) {
            return 0.3;
        }

        // 一般專題、懶人包、新聞報導
        if (containsAny(title,
                "專題", "新聞報導", "懶人包",
                "攻略", "怎麼選", "制度介紹")) {

            if (!containsAny(title,
                    "申請", "一覽表")) {
                return 0.45;
            }
        }

        // 優先保留具有申請或查詢用途的頁面
        if (containsAny(title,
                "獎學金一覽", "獎學金列表",
                "獎學金申請", "獎學金公告",
                "獎學金資訊", "獎助學金申請",
                "獎助學金辦法", "校內獎學金",
                "scholarship application")) {
            return 1.0;
        }

        if (containsAny(title,
                "獎學金", "獎助學金",
                "助學金", "scholarship")) {
            return 0.9;
        }

        if (containsAny(description,
                "獎學金", "獎助學金",
                "助學金", "scholarship")) {
            return 0.7;
        }

        if (containsAny(description,
                "補助", "grant", "financial aid")) {
            return 0.5;
        }

        return 0.3;
    }

    // R：搜尋關鍵字及指定學校的相關性
    // 依期中報告：R = ln(1 + Σ 位置權重 × 出現次數)
    //   標題 5、申請資格 3、獎助目的 2、其他內文 1
    //   其他內文依網頁長度修正：內文權重 / N，N = 0.5 + 0.5 × (L / L_avg)
    // 最後除以 ln(1 + 30) 縮放到大約 0～1，不影響排名先後
    public double calculateRelevance(
            Scholarship scholarship, String keyword) {

        return calculateRelevance(
                scholarship, keyword,
                scholarship.getContentLength()
        );
    }

    public double calculateRelevance(
            Scholarship scholarship, String keyword,
            double avgLength) {

        if (keyword == null || keyword.trim().isEmpty()) {
            return 0.5;
        }

        String title = safe(scholarship.getTitle())
                .toLowerCase(Locale.ROOT);

        String description = safe(scholarship.getDescription())
                .toLowerCase(Locale.ROOT);

        String url = safe(scholarship.getUrl())
                .toLowerCase(Locale.ROOT);

        // 全文：有讀到網頁就用主要內容，沒讀到就用摘要
        String content = safe(scholarship.getContentText())
                .toLowerCase(Locale.ROOT);
        if (content.isEmpty()) {
            content = description;
        }

        String query = keyword.trim()
                .toLowerCase(Locale.ROOT);

        // 找出使用者是否指定特定學校
        String[] schoolAliases = getSchoolAliases(query);

        boolean targetInTitle =
                containsAny(title, schoolAliases);

        boolean targetInDescription =
                containsAny(content, schoolAliases);

        boolean targetInUrl =
                containsAny(url, schoolAliases);

        // 指定學校卻完全找不到學校相關資訊
        if (schoolAliases.length > 0
                && !targetInTitle
                && !targetInDescription
                && !targetInUrl) {
            return 0.05;
        }

        // 「獎學金」等詞每一頁都有，不計入 R
        List<String> words = new ArrayList<>();
        for (String word : splitKeywords(query)) {
            if (!isScholarshipWord(word)) {
                words.add(word);
            }
        }

        // 只輸入「獎學金」時無法區分相關度，給中間值
        if (words.isEmpty()) {
            return 0.5;
        }

        String eligibility = findSection(content, ELIGIBILITY_LABELS);
        String purpose = findSection(content, PURPOSE_LABELS);

        // 長度修正
        double lengthFactor = 1.0;
        int length = content.length();
        if (avgLength > 0 && length > 0) {
            lengthFactor = (1 - LENGTH_B)
                    + LENGTH_B * (length / avgLength);
        }

        double total = 0.0;

        for (String word : words) {

            // 學校名稱可使用簡稱、英文名稱或網域匹配
            if (schoolAliases.length > 0
                    && isSchoolKeyword(word)) {

                if (targetInTitle) {
                    total += TITLE_WEIGHT;
                } else if (targetInUrl) {
                    total += ELIGIBILITY_WEIGHT;
                } else if (targetInDescription) {
                    total += BODY_WEIGHT;
                }
                continue;
            }

            int titleCount = countOccurrences(title, word);
            int eligibilityCount = countOccurrences(eligibility, word);
            int purposeCount = countOccurrences(purpose, word);

            // 內文次數要扣掉已經在其他位置算過的
            int bodyCount = countOccurrences(content, word)
                    - eligibilityCount - purposeCount;
            if (content.contains(title) && !title.isEmpty()) {
                bodyCount -= titleCount;
            }
            bodyCount = Math.max(0, bodyCount);

            total += TITLE_WEIGHT * titleCount
                    + ELIGIBILITY_WEIGHT * eligibilityCount
                    + PURPOSE_WEIGHT * purposeCount
                    + BODY_WEIGHT * bodyCount / lengthFactor;
        }

        double relevance =
                Math.log(1 + total) / Math.log(1 + R_REFERENCE);

        // 標題明確提到大學，但不是指定學校，
        // 而且網址也不屬於指定學校時，降低排名
        if (schoolAliases.length > 0
                && title.contains("大學")
                && !targetInTitle
                && !targetInUrl) {

            relevance = Math.min(relevance, 0.2);
        }

        return relevance;
    }

    private static final double TITLE_WEIGHT = 5;
    private static final double ELIGIBILITY_WEIGHT = 3;
    private static final double PURPOSE_WEIGHT = 2;
    private static final double BODY_WEIGHT = 1;

    // 長度修正強度 b（期中報告初始值 0.5）
    private static final double LENGTH_B = 0.5;

    // R 的縮放基準：加權總和為 30 時 R = 1
    private static final double R_REFERENCE = 30;

    // 段落只取標題詞後面這麼多字
    private static final int SECTION_LENGTH = 200;

    private static final String[] ELIGIBILITY_LABELS = {
            "申請資格", "申請對象", "補助對象", "獎助對象",
            "資格條件", "eligibility"
    };

    private static final String[] PURPOSE_LABELS = {
            "設置目的", "獎助目的", "設立宗旨", "宗旨", "目的"
    };

    // 找出段落：從標題詞開始往後取一段文字
    private String findSection(String content, String[] labels) {

        for (String label : labels) {
            int index = content.indexOf(label);
            if (index >= 0) {
                int end = Math.min(content.length(),
                        index + label.length() + SECTION_LENGTH);
                return content.substring(index, end);
            }
        }

        return "";
    }

    // 計算 word 在 text 裡出現幾次（不重疊）
    private int countOccurrences(String text, String word) {

        if (text == null || text.isEmpty()
                || word == null || word.isEmpty()) {
            return 0;
        }

        int count = 0;
        int index = text.indexOf(word);

        while (index >= 0) {
            count++;
            index = text.indexOf(word, index + word.length());
        }

        return count;
    }

    private boolean isScholarshipWord(String word) {

        return word.equals("獎學金")
                || word.equals("獎助學金")
                || word.equals("助學金")
                || word.equals("奨学金")
                || word.equals("장학금")
                || word.equals("scholarship")
                || word.equals("scholarships");
    }

    // 將搜尋詞拆成可比對的關鍵字
    private List<String> splitKeywords(String keyword) {

        List<String> words = new ArrayList<>();

        String[] parts = keyword.split("\\s+");

        for (String part : parts) {

            if (part.isEmpty()) {
                continue;
            }

            if (part.contains("獎學金")
                    && !part.equals("獎學金")) {

                String[] split =
                        part.split("獎學金", -1);

                for (String word : split) {
                    if (!word.isEmpty()
                            && !words.contains(word)) {
                        words.add(word);
                    }
                }

                if (!words.contains("獎學金")) {
                    words.add("獎學金");
                }

            } else if (!words.contains(part)) {
                words.add(part);
            }
        }

        return words;
    }

    // 辨識常見學校名稱及其別名
    private String[] getSchoolAliases(String query) {

        if (containsAny(query, "政治大學", "政大")) {
            return new String[] {
                "政治大學", "政大",
                "nccu.edu.tw", "nccudf.org.tw",
                "chengchi"
            };
        }

        if (containsAny(query,
                "臺灣大學", "台灣大學", "台大")) {
            return new String[] {
                "臺灣大學", "台灣大學",
                "台大", "ntu.edu.tw"
            };
        }

        if (containsAny(query,
                "清華大學", "清大")) {
            return new String[] {
                "清華大學", "清大",
                "nthu.edu.tw"
            };
        }

        if (containsAny(query,
                "成功大學", "成大")) {
            return new String[] {
                "成功大學", "成大",
                "ncku.edu.tw"
            };
        }

        if (containsAny(query, "東吳大學", "東吳")) {
            return new String[] {
                "東吳大學", "東吳",
                "scu.edu.tw"
            };
        }

        // 其他學校先以完整校名比對
        Pattern pattern = Pattern.compile(
                "([\\p{IsHan}]{2,12}(?:大學|學院))"
        );

        Matcher matcher = pattern.matcher(query);

        if (matcher.find()) {
            return new String[] {
                matcher.group(1).toLowerCase(Locale.ROOT)
            };
        }

        return new String[0];
    }

    // 判斷關鍵字是否包含學校名稱
    private boolean isSchoolKeyword(String word) {

        return containsAny(word,
                "大學", "學院", "政大",
                "台大", "清大", "成大", "東吳");
    }

    // V：申請時效性
    public double calculateValidity(
            Scholarship scholarship) {

        String deadline = safe(scholarship.getDeadline());

        Pattern pattern = Pattern.compile(
                "(20\\d{2}|1\\d{2})\\s*[年/.-]\\s*" +
                "(\\d{1,2})\\s*[月/.-]\\s*" +
                "(\\d{1,2})"
        );

        Matcher matcher = pattern.matcher(deadline);

        if (matcher.find()) {

            try {
                int year =
                        Integer.parseInt(matcher.group(1));

                int month =
                        Integer.parseInt(matcher.group(2));

                int day =
                        Integer.parseInt(matcher.group(3));

                // 民國年轉西元年
                if (year < 1911) {
                    year += 1911;
                }

                LocalDate date =
                        LocalDate.of(year, month, day);

                if (date.isBefore(LocalDate.now())) {
                    return 0.2;
                }

                return 1.0;

            } catch (Exception e) {
                return 0.7;
            }
        }

        // 沒有截止日時，改看標題與網址裡的年份（期中報告 V：只有發布日的情況）
        int year = latestYear(
                safe(scholarship.getTitle()) + " " +
                safe(scholarship.getUrl())
        );

        if (year > 0) {
            int thisYear = LocalDate.now().getYear();

            // 超過一年的舊資訊
            if (year < thisYear - 1) {
                return 0.3;
            }

            // 今年或去年（本學年內）
            return 0.8;
        }

        // 未知期限：給中性分數，而非視為有效
        return 0.7;
    }

    // 找出文字中最新的年份（西元 20xx 或民國 1xx 年 / 學年度）
    private int latestYear(String text) {

        int latest = 0;

        Matcher western = Pattern
                .compile("(?<!\\d)(20\\d{2})(?!\\d)")
                .matcher(text);
        while (western.find()) {
            latest = Math.max(latest, Integer.parseInt(western.group(1)));
        }

        Matcher roc = Pattern
                .compile("(?<!\\d)(1[0-4]\\d)\\s*(?:學年度|年度|年)")
                .matcher(text);
        while (roc.find()) {
            latest = Math.max(latest,
                    Integer.parseInt(roc.group(1)) + 1911);
        }

        // 太未來的數字多半不是年份
        if (latest > LocalDate.now().getYear() + 1) {
            return 0;
        }

        return latest;
    }

    // C：來源可信度的初步估計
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

            if (matchesDomain(host, "gov.tw") ||
                matchesDomain(host, "edu.tw") ||
                matchesDomain(host, "go.jp") ||
                matchesDomain(host, "ac.jp") ||
                matchesDomain(host, "gov") ||
                matchesDomain(host, "edu")) {

                return 1.0;
            }

            return 0.6;

        } catch (Exception e) {
            return 0.4;
        }
    }

    private boolean matchesDomain(
            String host, String domain) {

        return host.equals(domain) ||
               host.endsWith("." + domain);
    }

    // Q：獎學金資料完整度
    public double calculateQuality(
            Scholarship scholarship) {

        int count = 0;

        if (available(scholarship.getDescription())) {
            count++;
        }

        if (available(scholarship.getDeadline())) {
            count++;
        }

        if (available(scholarship.getEligibility())) {
            count++;
        }

        if (available(scholarship.getAmount())) {
            count++;
        }

        return 0.75 + 0.25 * count / 4.0;
    }

    // 判斷文字是否包含任一關鍵詞
    private boolean containsAny(
            String text, String... keywords) {

        if (text == null || keywords == null) {
            return false;
        }

        String lowerText = text.toLowerCase(Locale.ROOT);

        for (String keyword : keywords) {

            if (keyword != null
                    && !keyword.isEmpty()
                    && lowerText.contains(
                            keyword.toLowerCase(Locale.ROOT))) {

                return true;
            }
        }

        return false;
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    private boolean available(String value) {

        return value != null &&
               !value.trim().isEmpty() &&
               !value.equals("未提供") &&
               !value.equals("網站內容暫時無法讀取");
    }
}
