
package boogle;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Service;

@Service
public class SearchEngine {

    // 每個父網頁最多嘗試讀取 2 個子連結
    private static final int MAX_CHILD_LINKS = 2;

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

        // Step 1：呼叫 Tavily 搜尋
        List<Scholarship> searchResults =
                googleSearcher.search(keyword);

        // Step 2：處理每一筆搜尋結果
        for (Scholarship scholarship : searchResults) {

            // 建立父節點
            WebNode parentNode = new WebNode(scholarship);

            try {

                // 讀取父網頁 HTML
                String html =
                        htmlHandler.getHTML(scholarship.getUrl());

                // 擷取父網頁詳細資訊
                String pageText =
                        fillScholarshipDetails(scholarship, html);

                // 只保留與獎學金有關的搜尋結果
                if (!isScholarshipRelated(scholarship)
                        || !scorer.matchesSearchQuery(
                                scholarship,
                                keyword,
                                pageText
                        )) {
                    continue;
                }

                // 計算父網頁分數
                scorer.calculateScore(scholarship, keyword);

                // Step 3：擷取父網頁的子連結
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

                        // 計算子網頁分數
                        scorer.calculateScore(
                                childScholarship,
                                keyword
                        );

                        // 建立子節點
                        WebNode childNode =
                                new WebNode(childScholarship);

                        // 加入父節點
                        parentNode.addChild(childNode);

                    } catch (IOException e) {

                        // 子網頁無法讀取時直接略過
                        // 不影響其他搜尋結果
                    }
                }

            } catch (IOException e) {

                // 父網頁無法讀取時
                // 保留 Tavily 的搜尋標題與網址
                String searchSnippet =
                        scholarship.getDescription();
                scholarship.setDescription(
                        "網站內容暫時無法讀取"
                );

                // 無法讀取內容時，至少要求搜尋標題提及獎學金
                if (!isScholarshipRelated(scholarship)
                        || !scorer.matchesSearchQuery(
                                scholarship,
                                keyword,
                                searchSnippet
                        )) {
                    continue;
                }

                scorer.calculateScore(
                        scholarship,
                        keyword
                );
            }

            // Step 4：計算包含子節點的綜合分數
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

            } else {

                // 沒有子節點時保留父網頁分數
                scholarship.setScore(
                        roundScore(parentScore)
                );
            }

            rankedResults.add(scholarship);
        }

        // Step 5：指定學校結果優先，再依綜合分數排序
        rankedResults.sort(
                scorer.rankingComparator(keyword)
        );

        return rankedResults;
    }

    // 擷取網頁中的獎學金詳細資訊
    private String fillScholarshipDetails(
            Scholarship scholarship,
            String html) {

        String text = htmlHandler.extractText(html);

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

        return text;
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
               text.contains("financial aid");
    }

    // 分數四捨五入到小數點後四位
    private double roundScore(double score) {

        return Math.round(score * 10000.0) / 10000.0;
    }
}
