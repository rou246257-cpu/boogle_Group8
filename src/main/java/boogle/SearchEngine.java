
package boogle;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.stereotype.Service;

@Service
public class SearchEngine {

    // 每個父網頁最多讀取 3 個和獎學金有關的子連結
    // （期中報告設定上限為 5 個，平行處理後可以多讀一些）
    private static final int MAX_CHILD_LINKS = 3;

    // 同時處理幾個搜尋結果
    private static final int THREAD_COUNT = 8;

    // 單一搜尋結果最多等待幾秒
    private static final int RESULT_TIMEOUT_SECONDS = 25;

    // 整次搜尋最多等幾秒讀網頁，超過的網站直接放棄
    private static final int SEARCH_TIME_LIMIT_SECONDS = 15;

    // 去重加分：每多一個來源乘以 1.05，最多 1.2
    private static final double SOURCE_BONUS = 1.05;
    private static final double MAX_SOURCE_BONUS = 1.2;

    // 執行緒池：讓多個網頁同時下載，而不是一個一個等
    private final ExecutorService executor =
            Executors.newFixedThreadPool(THREAD_COUNT, task -> {
                Thread thread = new Thread(task, "boogle-search");
                // 程式結束時不必等這些執行緒
                thread.setDaemon(true);
                return thread;
            });

    private final GoogleSearcher googleSearcher;
    private final HTMLHandler htmlHandler;
    private final ScholarshipExtractor extractor;
    private final Scorer scorer;

    public SearchEngine(GoogleSearcher googleSearcher) {

        this.googleSearcher = googleSearcher;
        this.htmlHandler = new HTMLHandler();
        this.extractor = new ScholarshipExtractor();
        this.scorer = new Scorer();
    }

    // 執行完整搜尋流程
    public List<Scholarship> search(String keyword) {

        List<Scholarship> rankedResults = new ArrayList<>();

        if (keyword == null || keyword.trim().isEmpty()) {
            return rankedResults;
        }

        long startTime = System.currentTimeMillis();

        // Step 1：呼叫 Tavily 搜尋
        List<Scholarship> searchResults =
                googleSearcher.search(keyword);

        // Step 2：同時讀取每一筆搜尋結果與子網頁（平行處理）
        List<Future<Scholarship>> futures = new ArrayList<>();

        for (Scholarship scholarship : searchResults) {
            futures.add(executor.submit(
                    () -> fetchResult(scholarship, keyword)
            ));
        }

        List<Scholarship> fetched = new ArrayList<>();

        // 整次搜尋的截止時間：時間到還沒讀完的網站直接放棄
        long deadline = System.currentTimeMillis()
                + SEARCH_TIME_LIMIT_SECONDS * 1000L;

        // 依原本順序收集結果
        for (Future<Scholarship> future : futures) {

            try {

                long remaining = Math.max(
                        0, deadline - System.currentTimeMillis()
                );

                Scholarship result = future.get(
                        Math.min(remaining,
                                 RESULT_TIMEOUT_SECONDS * 1000L),
                        TimeUnit.MILLISECONDS
                );

                if (result != null) {
                    fetched.add(result);
                }

            } catch (TimeoutException e) {

                future.cancel(true);

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();
                break;

            } catch (ExecutionException e) {

                // 單一網站處理出錯時略過，不影響其他結果
                System.err.println(
                        "[Boogle] 處理搜尋結果失敗：" +
                        e.getCause()
                );
            }
        }

        // 優先顯示包含所有關鍵字的結果
        // 如果一筆都沒有（例如韓文關鍵字配英文網頁），改顯示相關的獎學金結果
        List<Scholarship> matched = new ArrayList<>();
        for (Scholarship scholarship : fetched) {
            if (scholarship.isQueryMatched()) {
                matched.add(scholarship);
            }
        }

        // 有完全符合的結果時只顯示那些；沒有的話保留全部
        // （SearchController 會用 isQueryMatched() 判斷要不要顯示提示）
        if (!matched.isEmpty()) {
            fetched = matched;
        }

        // Step 3：計算本次搜尋所有網頁的平均字數（R 的長度修正用）
        double avgLength = averageContentLength(fetched);

        // Step 4：計分（父網頁占 80%，子網頁平均占 20%）
        for (Scholarship scholarship : fetched) {
            scoreWithChildren(scholarship, keyword, avgLength);
        }

        // Step 5：合併重複的獎學金，被越多網站提到加成越多
        rankedResults = mergeDuplicates(fetched);

        // Step 6：指定學校結果優先，再依綜合分數排序
        rankedResults.sort(
                scorer.rankingComparator(keyword)
        );

        System.out.println(
                "[Boogle] 搜尋完成，共 " + rankedResults.size() +
                " 筆，耗時 " +
                (System.currentTimeMillis() - startTime) + " 毫秒"
        );

        return rankedResults;
    }

    // 讀取單一筆搜尋結果與它的子網頁，並擷取資訊
    // 不符合條件時回傳 null（計分在全部讀完後才做）
    private Scholarship fetchResult(
            Scholarship scholarship,
            String keyword) {

        try {

            // 讀取父網頁 HTML
            String html =
                    htmlHandler.getHTML(scholarship.getUrl());

            // 擷取父網頁詳細資訊
            String pageText =
                    fillScholarshipDetails(scholarship, html);

            // 只保留與獎學金有關的搜尋結果
            if (!isScholarshipRelated(scholarship)) {
                return null;
            }

            // 記錄是否包含所有關鍵字（沒有完全符合的結果時才會顯示這類）
            scholarship.setQueryMatched(
                    scorer.matchesSearchQuery(
                            scholarship, keyword, pageText
                    )
            );

            // 擷取父網頁中和獎學金有關的子連結
            List<String> childLinks =
                    htmlHandler.extractChildLinks(
                            html,
                            scholarship.getUrl()
                    );

            int attempts = 0;

            for (String childUrl : childLinks) {

                if (attempts >= MAX_CHILD_LINKS) {
                    break;
                }

                attempts++;

                try {

                    // 讀取子網頁
                    String childHtml =
                            htmlHandler.getHTML(childUrl);

                    // 擷取子網頁標題
                    String childTitle =
                            htmlHandler.extractTitle(childHtml);

                    if (childTitle.isEmpty()) {
                        childTitle = "相關子頁面";
                    }

                    // 建立子網頁的獎學金物件
                    Scholarship childScholarship =
                            new Scholarship(
                                    childTitle,
                                    childUrl
                            );

                    // 擷取子網頁詳細資料
                    String childText = fillScholarshipDetails(
                            childScholarship,
                            childHtml
                    );

                    // 只保留與獎學金有關的子頁面
                    if (!isScholarshipRelated(
                            childScholarship)
                            || !scorer.matchesSearchQuery(
                                    childScholarship,
                                    keyword,
                                    childText
                            )) {
                        continue;
                    }

                    // 記錄子網頁，之後計分並顯示在搜尋結果下方
                    scholarship.addChild(childScholarship);

                } catch (IOException e) {

                    // 子網頁無法讀取時直接略過
                    // 不影響其他搜尋結果
                }
            }

        } catch (IOException e) {

            // 父網頁無法讀取時（例如 PDF、網站拒絕程式讀取）
            // 改用 Tavily 提供的內容摘要來擷取資訊與計分
            String searchSnippet =
                    scholarship.getDescription();

            if (searchSnippet == null || searchSnippet.isBlank()) {

                scholarship.setDescription(
                        "網站內容暫時無法讀取"
                );

            } else {

                String snippetText =
                        htmlHandler.extractText(searchSnippet);

                fillDetailsFromText(scholarship, snippetText);
                scholarship.setFromSnippet(true);

                scholarship.setDescription(
                        "（網頁無法直接讀取，以下為搜尋摘要）" +
                        scholarship.getDescription()
                );
            }

            // 無法讀取內容時，至少要求搜尋標題提及獎學金
            if (!isScholarshipRelated(scholarship)) {
                return null;
            }

            scholarship.setQueryMatched(
                    scorer.matchesSearchQuery(
                            scholarship, keyword, searchSnippet
                    )
            );
        }

        return scholarship;
    }

    // 計算所有網頁（含子網頁）主要內容的平均字數
    private double averageContentLength(List<Scholarship> results) {

        long total = 0;
        int count = 0;

        for (Scholarship scholarship : results) {

            if (scholarship.getContentLength() > 0) {
                total += scholarship.getContentLength();
                count++;
            }

            for (Scholarship child : scholarship.getChildren()) {
                if (child.getContentLength() > 0) {
                    total += child.getContentLength();
                    count++;
                }
            }
        }

        return count == 0 ? 0 : (double) total / count;
    }

    // 計算父網頁與子網頁的分數，並用 WebNode 合併成綜合分數
    private void scoreWithChildren(
            Scholarship scholarship,
            String keyword,
            double avgLength) {

        // 計算父網頁分數
        scorer.calculateScore(scholarship, keyword, avgLength);

        // 建立父節點
        WebNode parentNode = new WebNode(scholarship);

        for (Scholarship child : scholarship.getChildren()) {

            // 計算子網頁分數
            scorer.calculateScore(child, keyword, avgLength);
            child.setScore(roundScore(child.getScore()));

            // 建立子節點並加入父節點
            parentNode.addChild(new WebNode(child));
        }

        scholarship.sortChildren();

        double parentScore = scholarship.getScore();

        int childCount =
                parentNode.countDescendants();

        if (childCount > 0) {

            // WebNode 計算父節點與子節點分數總和
            double totalScore =
                    parentNode.calculateTotalScore();

            double childTotal =
                    totalScore - parentScore;

            double childAverage =
                    childTotal / childCount;

            // 父網頁占 80%，子網頁平均占 20%
            double finalScore =
                    parentScore * 0.8 +
                    childAverage * 0.2;

            scholarship.setScore(
                    roundScore(finalScore)
            );
            scholarship.setIncludesChildScore(true);

        } else {

            // 沒有子節點時保留父網頁分數
            scholarship.setScore(
                    roundScore(parentScore)
            );
        }
    }

    // 合併重複的獎學金（期中報告「去重加分」）
    // 名稱相同的視為同一筆，保留可信度最高的來源
    // 每多一個來源分數乘以 1.05，最多乘以 1.2
    private List<Scholarship> mergeDuplicates(List<Scholarship> results) {

        Map<String, List<Scholarship>> groups = new LinkedHashMap<>();

        for (Scholarship scholarship : results) {
            String key = duplicateKey(scholarship.getTitle());
            // 太短的名稱（例如「獎學金」）無法判斷是否同一筆，不合併
            if (key.length() < 6) {
                key = "#" + scholarship.getUrl();
            }
            groups.computeIfAbsent(key, k -> new ArrayList<>())
                    .add(scholarship);
        }

        List<Scholarship> merged = new ArrayList<>();

        for (List<Scholarship> group : groups.values()) {

            // 可信度高的優先，再比分數
            group.sort((a, b) -> {
                int byCredibility = Double.compare(
                        b.getCredibilityScore(),
                        a.getCredibilityScore()
                );
                return byCredibility != 0
                        ? byCredibility
                        : Double.compare(b.getScore(), a.getScore());
            });

            Scholarship best = group.get(0);

            if (group.size() > 1) {

                for (int i = 1; i < group.size(); i++) {
                    best.addOtherSource(group.get(i).getUrl());
                }

                double bonus = Math.min(
                        MAX_SOURCE_BONUS,
                        Math.pow(SOURCE_BONUS, group.size() - 1)
                );

                best.setSourceCount(group.size());
                best.setSourceBonus(roundScore(bonus));
                best.setScore(roundScore(best.getScore() * bonus));
            }

            merged.add(best);
        }

        return merged;
    }

    // 比對用的名稱：取含有「獎」的那一段，去掉空白與符號
    // 例如「福蓮獎學金實施辦法 - 輔仁大學哲學系」→「福蓮獎學金實施辦法」
    private String duplicateKey(String title) {

        if (title == null) {
            return "";
        }

        String[] parts = title.split("\\s[-|–—]\\s|\\s*[｜|]\\s*");
        String chosen = parts[0];

        for (String part : parts) {
            String lower = part.toLowerCase(Locale.ROOT);
            if (part.contains("獎") || part.contains("助學金")
                    || lower.contains("scholarship")) {
                chosen = part;
                break;
            }
        }

        return chosen.toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\p{Punct}（）()【】「」、，。：]", "");
    }

    // 擷取網頁中的獎學金詳細資訊
    private String fillScholarshipDetails(
            Scholarship scholarship,
            String html) {

        // 只取主要內容，去掉導覽列、頁首、頁尾
        String text = htmlHandler.extractMainText(html);

        fillDetailsFromText(scholarship, text);

        return text;
    }

    // 從純文字擷取摘要、截止日、資格、金額
    // （網頁內容或 Tavily 摘要都可以用）
    private void fillDetailsFromText(
            Scholarship scholarship,
            String text) {

        // 保留全文，計算 R 時使用
        scholarship.setContentText(text);

        // 儲存前 300 字作為摘要
        if (text.length() > 300) {
            scholarship.setDescription(
                    text.substring(0, 300)
            );
        } else {
            scholarship.setDescription(text);
        }

        // 使用已完成的 ScholarshipExtractor
        scholarship.setDeadline(
                extractor.extractDeadline(
                        scholarship.getTitle(),
                        text,
                        scholarship.getUrl()
                )
        );

        boolean listingPage =
                extractor.isScholarshipListingPage(
                        scholarship.getTitle(),
                        text,
                        scholarship.getUrl()
                );
        scholarship.setListingPage(listingPage);
        scholarship.setEligibility(listingPage
                ? "未提供"
                : extractor.extractEligibility(text));
        scholarship.setAmount(
                extractor.extractAmount(
                        scholarship.getTitle(),
                        text,
                        scholarship.getUrl()
                )
        );

    }

    // 判斷網頁是否與獎學金有關
    private boolean isScholarshipRelated(
            Scholarship scholarship) {

        String text = (
                scholarship.getTitle() + " " +
                scholarship.getDescription()
        ).toLowerCase(Locale.ROOT);

        return text.contains("獎學金") ||
               text.contains("獎助學金") ||
               text.contains("助學金") ||
               text.contains("scholarship") ||
               text.contains("奨学金") ||
               text.contains("장학금") ||
               text.contains("financial aid");
    }

    // 分數四捨五入到小數點後四位
    private double roundScore(double score) {

        return Math.round(score * 10000.0) / 10000.0;
    }
}
