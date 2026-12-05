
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

        double T = calculateTopic(scholarship);
        double R = calculateRelevance(scholarship, keyword);
        double V = calculateValidity(scholarship);
        double C = calculateCredibility(scholarship);
        double Q = calculateQuality(scholarship);

        double score = T * R * V * C * Q;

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

    // T：主題相關性與申請資訊價值
    public double calculateTopic(Scholarship scholarship) {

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
    public double calculateRelevance(
            Scholarship scholarship, String keyword) {

        if (keyword == null || keyword.trim().isEmpty()) {
            return 0.5;
        }

        String title = safe(scholarship.getTitle())
                .toLowerCase(Locale.ROOT);

        String description = safe(scholarship.getDescription())
                .toLowerCase(Locale.ROOT);

        String url = safe(scholarship.getUrl())
                .toLowerCase(Locale.ROOT);

        String query = keyword.trim()
                .toLowerCase(Locale.ROOT);

        // 找出使用者是否指定特定學校
        String[] schoolAliases = getSchoolAliases(query);

        boolean targetInTitle =
                containsAny(title, schoolAliases);

        boolean targetInDescription =
                containsAny(description, schoolAliases);

        boolean targetInUrl =
                containsAny(url, schoolAliases);

        // 指定學校卻完全找不到學校相關資訊
        if (schoolAliases.length > 0
                && !targetInTitle
                && !targetInDescription
                && !targetInUrl) {
            return 0.05;
        }

        if (title.contains(query)) {
            return 1.0;
        }

        List<String> words = splitKeywords(query);

        if (words.isEmpty()) {
            return 0.5;
        }

        double total = 0.0;

        for (String word : words) {

            // 學校名稱可使用簡稱、英文名稱或網域匹配
            if (schoolAliases.length > 0
                    && isSchoolKeyword(word)) {

                if (targetInTitle) {
                    total += 1.0;
                } else if (targetInUrl) {
                    total += 0.9;
                } else if (targetInDescription) {
                    total += 0.8;
                }

            } else if (title.contains(word)) {
                total += 1.0;

            } else if (description.contains(word)) {
                total += 0.7;
            }
        }

        double ratio = total / words.size();
        double relevance = 0.2 + 0.8 * ratio;

        // 標題明確提到大學，但不是指定學校，
        // 而且網址也不屬於指定學校時，降低排名
        if (schoolAliases.length > 0
                && title.contains("大學")
                && !targetInTitle
                && !targetInUrl) {

            relevance = Math.min(relevance, 0.2);
        }

        return Math.min(1.0, relevance);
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

        // 未知期限：給中性分數，而非視為有效
        return 0.7;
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
