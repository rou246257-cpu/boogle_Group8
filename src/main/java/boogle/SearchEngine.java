
package boogle;

import java.io.IOException;
import java.net.URI;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.CompletionService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Service;
import jakarta.annotation.PreDestroy;

@Service
public class SearchEngine {

    // ==========================================
    // 1. 搜尋效能設定
    // ==========================================

    private static final int MAX_CHILD_LINKS = 2;

    private static final int THREAD_COUNT = 12;

    // Tavily 回傳結果後，最多等待 5 秒讀取網頁
    private static final int SEARCH_TIME_LIMIT_SECONDS = 10;

    private static final long SEARCH_CACHE_TTL_MILLIS =
            TimeUnit.MINUTES.toMillis(5);

    private static final long PARTIAL_CACHE_TTL_MILLIS =
            TimeUnit.MINUTES.toMillis(1);

    private static final int MAX_CACHED_SEARCHES = 20;

    private static final double SOURCE_BONUS = 1.05;

    private static final double MAX_SOURCE_BONUS = 1.2;

    private final Map<String, CachedSearch> searchCache =
            new LinkedHashMap<>(16, 0.75f, true);

    private final ExecutorService executor =
            Executors.newFixedThreadPool(
                    THREAD_COUNT,
                    task -> {

                        Thread thread =
                                new Thread(task, "boogle-search");

                        thread.setDaemon(true);

                        return thread;
                    }
            );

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

    @PreDestroy
    public void shutdown() {

        executor.shutdownNow();
    }

    // ==========================================
    // 2. 快取資料結構
    // ==========================================

    private static class CachedSearch {

        private final List<Scholarship> results;

        private final long savedAt;

        private final long ttlMillis;

        private CachedSearch(
                List<Scholarship> results,
                long ttlMillis) {

            this.results = List.copyOf(results);

            this.savedAt = System.currentTimeMillis();

            this.ttlMillis = ttlMillis;
        }

        private boolean isExpired(long now) {

            return now - savedAt >= ttlMillis;
        }
    }

    // 保留原始搜尋摘要
    // 網頁逾時時可以建立獨立的備援結果

    private record Candidate(
            String title,
            String url,
            String snippet) {
    }

    // ==========================================
    // 3. 執行搜尋
    // ==========================================

    public List<Scholarship> search(String keyword) {

        if (keyword == null || keyword.isBlank()) {

            return new ArrayList<>();
        }

        String cacheKey = normalizeKeyword(keyword);

        long startTime = System.currentTimeMillis();

        // Step 0：查詢快取

        List<Scholarship> cached =
                getCachedResults(cacheKey);

        if (cached != null) {

            System.out.println(
                    "[Boogle] 搜尋快取命中，共 " +
                    cached.size() +
                    " 筆，耗時 " +
                    (System.currentTimeMillis() - startTime) +
                    " 毫秒"
            );

            return cached;
        }

        // Step 1：呼叫 Tavily

        long apiStart = System.currentTimeMillis();

        List<Scholarship> searchResults =
                googleSearcher.search(keyword);

        long apiTime =
                System.currentTimeMillis() - apiStart;

        System.out.println(
                "[Boogle Timing] Tavily API：" +
                apiTime + " ms"
        );

        // Step 2：下載前先進行網址去重

        List<Scholarship> uniqueResults =
                removeDuplicateUrls(searchResults);

        System.out.println(
                "[Boogle] 原始候選：" +
                searchResults.size() +
                "，去重後：" +
                uniqueResults.size()
        );

        // Step 3：建立平行搜尋工作

        CompletionService<Scholarship> completionService =
                new ExecutorCompletionService<>(executor);

        Map<Future<Scholarship>, Candidate> pending =
                new LinkedHashMap<>();

        long fetchStart = System.currentTimeMillis();

        long deadline = System.nanoTime() +
                TimeUnit.SECONDS.toNanos(
                        SEARCH_TIME_LIMIT_SECONDS
                );

        for (Scholarship scholarship : uniqueResults) {

            Candidate candidate = new Candidate(
                    scholarship.getTitle(),
                    scholarship.getUrl(),
                    scholarship.getDescription()
            );

            Future<Scholarship> future =
                    completionService.submit(
                            () -> fetchResult(
                                    scholarship,
                                    keyword,
                                    deadline
                            )
                    );

            pending.put(future, candidate);
        }

        List<Scholarship> fetched =
                new ArrayList<>();

        boolean complete = true;

        int fallbackCount = 0;

        // Step 4：先完成的網頁先收集

        while (!pending.isEmpty()) {

            long remaining =
                    deadline - System.nanoTime();

            if (remaining <= 0) {

                complete = false;

                break;
            }

            try {

                Future<Scholarship> future =
                        completionService.poll(
                                remaining,
                                TimeUnit.NANOSECONDS
                        );

                if (future == null) {

                    complete = false;

                    break;
                }

                Candidate candidate =
                        pending.remove(future);

                try {

                    Scholarship result = future.get();

                    if (result != null) {

                        fetched.add(result);

                        if (Thread.currentThread()
                                .isInterrupted()) {

                            complete = false;

                            break;
                        }
                    }

                } catch (ExecutionException e) {

                    complete = false;

                    Scholarship fallback =
                            createFallback(
                                    candidate,
                                    keyword
                            );

                    if (fallback != null) {

                        fetched.add(fallback);

                        fallbackCount++;
                    }
                }

            } catch (InterruptedException e) {

                complete = false;

                Thread.currentThread().interrupt();

                break;
            }
        }

        // Step 5：尚未完成的網站改用搜尋摘要
        // 不因為單一網站太慢而失去全部結果

        for (Map.Entry<Future<Scholarship>, Candidate> entry
                : pending.entrySet()) {

            Future<Scholarship> future =
                    entry.getKey();

            if (future.isDone() && !future.isCancelled()) {

                try {

                    Scholarship result = future.get();

                    if (result != null) {

                        fetched.add(result);
                    }

                    continue;

                } catch (ExecutionException e) {

                    complete = false;

                } catch (InterruptedException e) {

                    Thread.currentThread().interrupt();
                }
            }

            future.cancel(true);

            if (Thread.currentThread().isInterrupted()) {

                continue;
            }

            Scholarship fallback =
                    createFallback(
                            entry.getValue(),
                            keyword
                    );

            if (fallback != null) {

                fetched.add(fallback);

                fallbackCount++;
            }
        }

        long fetchTime =
                System.currentTimeMillis() - fetchStart;

        System.out.println(
                "[Boogle Timing] 網頁讀取及摘要備援：" +
                fetchTime + " ms"
        );

        System.out.println(
                "[Boogle] 逾時或失敗摘要備援：" +
                fallbackCount + " 筆"
        );

        // Step 6：優先保留符合關鍵字的結果

        List<Scholarship> matched =
                new ArrayList<>();

        for (Scholarship scholarship : fetched) {

            if (scholarship.isQueryMatched()) {

                matched.add(scholarship);
            }
        }

        // 若沒有完全符合的結果，
        // 保留相關獎學金資料

        if (!matched.isEmpty()) {

            fetched = matched;
        }

        // Step 7：計算平均內容長度

        long rankingStart =
                System.currentTimeMillis();

        double avgLength =
                averageContentLength(fetched);

        // Step 8：計算父網頁與子網頁分數

        for (Scholarship scholarship : fetched) {

            scoreWithChildren(
                    scholarship,
                    keyword,
                    avgLength
            );
        }

        // Step 9：合併重複結果

        fetched.removeIf(scholarship ->
                scholarship.getScore() <= 0.0
        );

        List<Scholarship> rankedResults =
                mergeDuplicates(fetched);

        // Step 10：使用原本的評分排序

        rankedResults.sort(
                scorer.rankingComparator(keyword)
        );

        System.out.println(
                "[Boogle Timing] 評分與排序：" +
                (System.currentTimeMillis() - rankingStart) +
                " ms"
        );

        // Step 11：儲存快取

        if (!rankedResults.isEmpty()
                && !Thread.currentThread().isInterrupted()) {

            saveCachedResults(
                    cacheKey,
                    rankedResults,
                    complete
            );
        }

        System.out.println(
                "[Boogle] 搜尋完成，共 " +
                rankedResults.size() +
                " 筆，耗時 " +
                (System.currentTimeMillis() - startTime) +
                " 毫秒"
        );

        return rankedResults;
    }

    // ==========================================
    // 4. 搜尋關鍵字正規化
    // ==========================================

    private String normalizeKeyword(String keyword) {

        return Normalizer.normalize(
                keyword,
                Normalizer.Form.NFKC
        )
        .trim()
        .replaceAll("\\s+", " ")
        .toLowerCase(Locale.ROOT);
    }

    // ==========================================
    // 5. 讀取搜尋快取
    // ==========================================

    private List<Scholarship> getCachedResults(
            String keyword) {

        synchronized (searchCache) {

            long now = System.currentTimeMillis();

            searchCache.entrySet().removeIf(
                    entry ->
                            entry.getValue().isExpired(now)
            );

            CachedSearch cached =
                    searchCache.get(keyword);

            if (cached == null) {

                return null;
            }

            List<Scholarship> results =
                    new ArrayList<>(cached.results);

            refreshCachedDeadlines(results);

            return results;
        }
    }

    void refreshCachedDeadlines(
            List<Scholarship> results) {

        for (Scholarship scholarship : results) {

            String content =
                    scholarship.getContentText();

            if (content.isBlank()) {

                continue;
            }

            scholarship.setDeadline(
                    extractor.extractDeadline(
                            scholarship.getTitle(),
                            content,
                            scholarship.getUrl()
                    )
            );
        }
    }

    // ==========================================
    // 6. 儲存搜尋快取
    // ==========================================

    private void saveCachedResults(
            String keyword,
            List<Scholarship> results,
            boolean complete) {

        long ttl = complete
                ? SEARCH_CACHE_TTL_MILLIS
                : PARTIAL_CACHE_TTL_MILLIS;

        synchronized (searchCache) {

            long now = System.currentTimeMillis();

            searchCache.entrySet().removeIf(
                    entry ->
                            entry.getValue().isExpired(now)
            );

            searchCache.put(
                    keyword,
                    new CachedSearch(results, ttl)
            );

            while (searchCache.size()
                    > MAX_CACHED_SEARCHES) {

                String oldestKey =
                        searchCache.keySet()
                                .iterator().next();

                searchCache.remove(oldestKey);
            }
        }
    }

    // ==========================================
    // 7. 下載前先移除重複網址
    // ==========================================

    private List<Scholarship> removeDuplicateUrls(
            List<Scholarship> results) {

        Map<String, Scholarship> unique =
                new LinkedHashMap<>();

        for (Scholarship scholarship : results) {

            String key =
                    normalizeUrl(scholarship.getUrl());

            if (!key.isBlank()) {

                unique.putIfAbsent(key, scholarship);
            }
        }

        return new ArrayList<>(unique.values());
    }

    // ==========================================
    // 8. 網址正規化
    // ==========================================

    private String normalizeUrl(String url) {

        if (url == null || url.isBlank()) {

            return "";
        }

        try {

            URI uri = URI.create(url).normalize();

            String host = uri.getHost();

            if (host == null) {

                return url;
            }

            host = host.toLowerCase(Locale.ROOT);

            if (host.startsWith("www.")) {

                host = host.substring(4);
            }

            String path = uri.getRawPath();

            if (path == null || path.isEmpty()) {

                path = "/";
            }

            if (path.length() > 1) {

                path = path.replaceAll("/+$", "");
            }

            String query = uri.getRawQuery();

            List<String> retained =
                    new ArrayList<>();

            // 移除追蹤參數，
            // 保留可能影響獎學金內容的參數

            if (query != null) {

                for (String parameter : query.split("&")) {

                    String name = parameter
                            .split("=", 2)[0]
                            .toLowerCase(Locale.ROOT);

                    if (name.startsWith("utm_")
                            || name.equals("fbclid")
                            || name.equals("gclid")
                            || name.equals("msclkid")) {

                        continue;
                    }

                    // JASSO 的顯示模式參數

                    if ((host.equals("jasso.go.jp")
                            || host.endsWith(".jasso.go.jp"))
                            && name.equals("vm")) {

                        continue;
                    }

                    retained.add(parameter);
                }
            }

            String cleanQuery =
                    retained.isEmpty()
                            ? ""
                            : "?" + String.join("&", retained);

            return uri.getScheme().toLowerCase(Locale.ROOT)
                    + "://" + host
                    + (uri.getPort() == -1
                        || uri.getPort() == 443
                        ? ""
                        : ":" + uri.getPort())
                    + path
                    + cleanQuery;

        } catch (IllegalArgumentException e) {

            return url;
        }
    }

    // ==========================================
    // 9. 讀取父網頁與子網頁
    // ==========================================

    private Scholarship fetchResult(
            Scholarship scholarship,
            String keyword,
            long deadline) {

        Candidate original = new Candidate(
                scholarship.getTitle(),
                scholarship.getUrl(),
                scholarship.getDescription()
        );

        try {

            if (System.nanoTime() >= deadline
                    || Thread.currentThread().isInterrupted()) {

                return createFallback(original, keyword);
            }

            String html =
                    htmlHandler.getHTML(
                            scholarship.getUrl()
                    );

            String pageText =
                    fillScholarshipDetails(
                            scholarship,
                            html
                    );

            if (!isScholarshipRelated(
                    scholarship, pageText)) {

                return null;
            }

            scholarship.setQueryMatched(
                    scorer.matchesSearchQuery(
                            scholarship,
                            keyword,
                            pageText
                    )
            );

            // 剩餘時間不足時不再讀取子網頁

            if (deadline - System.nanoTime()
                    < TimeUnit.MILLISECONDS.toNanos(800)) {

                return scholarship;
            }

            List<String> childLinks =
                    htmlHandler.extractChildLinks(
                            html,
                            scholarship.getUrl()
                    );

            Set<String> visited =
                    new LinkedHashSet<>();

            visited.add(
                    normalizeUrl(scholarship.getUrl())
            );

            int attempts = 0;

            for (String childUrl : childLinks) {

                if (attempts >= MAX_CHILD_LINKS) {

                    break;
                }

                if (Thread.currentThread().isInterrupted()
                        || deadline - System.nanoTime()
                        < TimeUnit.MILLISECONDS.toNanos(800)) {

                    break;
                }

                String childKey =
                        normalizeUrl(childUrl);

                if (!visited.add(childKey)) {

                    continue;
                }

                attempts++;

                try {

                    String childHtml =
                            htmlHandler.getHTML(childUrl);

                    String childTitle =
                            htmlHandler.extractTitle(childHtml);

                    if (childTitle.isBlank()) {

                        childTitle = "相關子頁面";
                    }

                    Scholarship child =
                            new Scholarship(
                                    childTitle,
                                    childUrl
                            );

                    String childText =
                            fillScholarshipDetails(
                                    child,
                                    childHtml
                            );

                    // 子網頁必須符合搜尋關鍵字

                    if (!isScholarshipRelated(
                            child, childText)) {

                        continue;
                    }

                    if (!scorer.matchesSearchQuery(
                            child,
                            keyword,
                            childText)) {

                        continue;
                    }

                    // 避免只因內文提到 JASSO，
                    // 就將 MEXT 文章當成主要子網頁

                    if (!isSpecificTopicRelated(
                            childTitle,
                            childUrl,
                            keyword)) {

                        continue;
                    }

                    child.setQueryMatched(true);

                    scholarship.addChild(child);

                } catch (IOException e) {

                    // 單一子網頁失敗不影響父網頁
                }
            }

            return scholarship;

        } catch (IOException e) {

            return createFallback(original, keyword);
        }
    }

    // ==========================================
    // 10. 搜尋摘要備援
    // ==========================================

    private Scholarship createFallback(
            Candidate candidate,
            String keyword) {

        if (candidate == null) {

            return null;
        }

        // 建立獨立物件，避免與下載中的執行緒
        // 同時修改同一個 Scholarship

        Scholarship scholarship =
                new Scholarship(
                        candidate.title(),
                        candidate.url()
                );

        String snippet = candidate.snippet();

        if (snippet == null || snippet.isBlank()) {

            return null;
        }

        String text =
                htmlHandler.extractText(snippet);

        if (text.isBlank()) {

            text = snippet;
        }

        fillDetailsFromText(
                scholarship,
                text
        );

        if (!isScholarshipRelated(
                scholarship, text)) {

            return null;
        }

        scholarship.setFromSnippet(true);

        scholarship.setDescription(
                "（網頁無法直接讀取，以下為搜尋摘要）" +
                scholarship.getDescription()
        );

        scholarship.setQueryMatched(
                scorer.matchesSearchQuery(
                        scholarship,
                        keyword,
                        text
                )
        );

        return scholarship;
    }

    // ==========================================
    // 11. 特定獎學金主題比對
    // ==========================================

    private boolean isSpecificTopicRelated(
            String title,
            String url,
            String keyword) {

        String target = (
                title + " " + url
        ).toLowerCase(Locale.ROOT);

        String query =
                keyword.toLowerCase(Locale.ROOT);

        String[] programs = {

                "jasso",
                "mext",
                "gks",
                "fulbright",
                "chevening",
                "erasmus"
        };

        for (String program : programs) {

            if (query.matches(
                    "(?s).*\\b" + program + "\\b.*")) {

                if (!target.contains(program)) {

                    return false;
                }
            }
        }

        return true;
    }

    // ==========================================
    // 12. 計算平均內容長度
    // ==========================================

    private double averageContentLength(
            List<Scholarship> results) {

        long total = 0;

        int count = 0;

        for (Scholarship scholarship : results) {

            if (scholarship.getContentLength() > 0) {

                total += scholarship.getContentLength();

                count++;
            }

            for (Scholarship child
                    : scholarship.getChildren()) {

                if (child.getContentLength() > 0) {

                    total += child.getContentLength();

                    count++;
                }
            }
        }

        return count == 0
                ? 0
                : (double) total / count;
    }

    // ==========================================
    // 13. 計算父子網頁分數
    // ==========================================

    private void scoreWithChildren(
            Scholarship scholarship,
            String keyword,
            double avgLength) {

        // 保留原本 T × R × V × C × Q 公式

        scorer.calculateScore(
                scholarship,
                keyword,
                avgLength
        );

        WebNode parentNode =
                new WebNode(scholarship);

        for (Scholarship child
                : scholarship.getChildren()) {

            scorer.calculateScore(
                    child,
                    keyword,
                    avgLength
            );

            child.setScore(
                    roundScore(child.getScore())
            );

            parentNode.addChild(
                    new WebNode(child)
            );
        }

        scholarship.sortChildren();

        double parentScore =
                scholarship.getScore();

        int childCount =
                parentNode.countDescendants();

        if (childCount > 0) {

            double totalScore =
                    parentNode.calculateTotalScore();

            double childTotal =
                    totalScore - parentScore;

            double childAverage =
                    childTotal / childCount;

            // 保留原本父網頁 80%
            // 子網頁平均分數 20%

            double finalScore =
                    parentScore * 0.8
                    + childAverage * 0.2;

            scholarship.setScore(
                    roundScore(finalScore)
            );

            scholarship.setIncludesChildScore(true);

        } else {

            scholarship.setScore(
                    roundScore(parentScore)
            );
        }
    }

    // ==========================================
    // 14. 合併重複結果
    // ==========================================

    private List<Scholarship> mergeDuplicates(
            List<Scholarship> results) {

        Map<String, Scholarship> uniqueUrls =
                new LinkedHashMap<>();

        for (Scholarship scholarship : results) {

            String key =
                    normalizeUrl(scholarship.getUrl());

            Scholarship existing =
                    uniqueUrls.get(key);

            if (existing == null
                    || scholarship.getScore()
                    > existing.getScore()) {

                uniqueUrls.put(key, scholarship);
            }
        }

        Map<String, List<Scholarship>> groups =
                new LinkedHashMap<>();

        for (Scholarship scholarship
                : uniqueUrls.values()) {

            String key =
                    duplicateKey(scholarship.getTitle());

            if (key.length() < 6
                    || isGenericTitle(key)) {

                key = "#" +
                        normalizeUrl(scholarship.getUrl());
            }

            groups.computeIfAbsent(
                    key,
                    k -> new ArrayList<>()
            ).add(scholarship);
        }

        List<Scholarship> merged =
                new ArrayList<>();

        for (List<Scholarship> group : groups.values()) {

            group.sort((a, b) -> {

                int credibility = Double.compare(
                        b.getCredibilityScore(),
                        a.getCredibilityScore()
                );

                return credibility != 0
                        ? credibility
                        : Double.compare(
                                b.getScore(),
                                a.getScore()
                        );
            });

            Scholarship best = group.get(0);

            Set<String> sourceHosts =
                    new LinkedHashSet<>();

            sourceHosts.add(
                    sourceHost(best.getUrl())
            );

            for (int i = 1; i < group.size(); i++) {

                Scholarship other = group.get(i);

                String host =
                        sourceHost(other.getUrl());

                // 同一網站不重複計算來源加分

                if (sourceHosts.add(host)) {

                    best.addOtherSource(other.getUrl());
                }
            }

            int sourceCount = sourceHosts.size();

            if (sourceCount > 1) {

                double bonus = Math.min(
                        MAX_SOURCE_BONUS,
                        Math.pow(
                                SOURCE_BONUS,
                                sourceCount - 1
                        )
                );

                best.setSourceCount(sourceCount);

                best.setSourceBonus(
                        roundScore(bonus)
                );

                best.setScore(
                        roundScore(
                                best.getScore() * bonus
                        )
                );
            }

            merged.add(best);
        }

        return merged;
    }

    private String sourceHost(String url) {

        try {

            String host =
                    URI.create(url).getHost();

            if (host == null) {

                return url;
            }

            return host.toLowerCase(Locale.ROOT)
                    .replaceFirst("^www\\.", "");

        } catch (IllegalArgumentException e) {

            return url;
        }
    }

    private boolean isGenericTitle(String key) {

        return key.equals("scholarship")
                || key.equals("scholarships")
                || key.equals("獎學金")
                || key.equals("獎助學金")
                || key.equals("奨学金")
                || key.equals("장학금");
    }

    private String duplicateKey(String title) {

        if (title == null) {

            return "";
        }

        String[] parts = title.split(
                "\\s[-|–—]\\s|\\s*[｜|]\\s*"
        );

        if (parts.length == 0) {

            return "";
        }

        String chosen = parts[0];

        for (String part : parts) {

            String lower =
                    part.toLowerCase(Locale.ROOT);

            if (part.contains("獎")
                    || part.contains("助學金")
                    || part.contains("奨学金")
                    || part.contains("장학금")
                    || lower.contains("scholarship")) {

                chosen = part;

                break;
            }
        }

        return Normalizer.normalize(
                chosen,
                Normalizer.Form.NFKC
        )
        .toLowerCase(Locale.ROOT)
        .replaceAll(
                "[\\s\\p{Punct}（）()【】「」、，。：]",
                ""
        );
    }

    // ==========================================
    // 15. 擷取網頁詳細資料
    // ==========================================

    private String fillScholarshipDetails(
            Scholarship scholarship,
            String html) {

        String text =
                htmlHandler.extractMainText(html);

        if (text.isBlank()) {

            text = htmlHandler.extractText(html);
        }

        // 正文裡沒有任何完整日期時，補上正文外的發布日期，
        // 讓沒寫年份的截止日（例如「9/22前」）可以推算年份

        if (ScholarshipExtractor.findLatestPageDate(text)
                == null) {

            String publishDates =
                    htmlHandler.extractPublishDates(
                            html,
                            scholarship.getTitle()
                    );

            if (!publishDates.isBlank()) {

                text = text + "\n發布日期：" + publishDates;
            }
        }

        fillDetailsFromText(
                scholarship,
                text
        );

        return text;
    }

    private void fillDetailsFromText(
            Scholarship scholarship,
            String text) {

        if (text == null) {

            text = "";
        }

        scholarship.setContentText(text);

        scholarship.setDescription(
                text.length() > 300
                        ? text.substring(0, 300)
                        : text
        );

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

        scholarship.setEligibility(
                listingPage
                        ? "未提供"
                        : extractor.extractEligibility(text)
        );

        scholarship.setAmount(
                extractor.extractAmount(
                        scholarship.getTitle(),
                        text,
                        scholarship.getUrl()
                )
        );
    }

    // ==========================================
    // 16. 多語言獎學金相關性判斷
    // ==========================================

    static boolean isScholarshipRelated(
            Scholarship scholarship,
            String content) {

        String title = scholarship.getTitle() == null
                ? ""
                : scholarship.getTitle().toLowerCase(
                        Locale.ROOT
                );

        String text = (

                scholarship.getTitle() + " " +
                scholarship.getDescription() + " " +
                (content == null ? "" : content)

        ).toLowerCase(Locale.ROOT);

        String[] words = {

                // 中文
                "獎學金",
                "獎助學金",
                "助學金",
                "奖学金",
                "助学金",
                "留學補助",

                // 英文
                "scholarship",
                "financial aid",
                "study grant",
                "student grant",
                "fellowship",
                "bursary",
                "stipend",

                // 日文
                "奨学金",
                "学習奨励費",
                "留学支援制度",

                // 韓文
                "장학금",
                "장학생",
                "유학 지원금"
        };

        String[] nonScholarshipCategoryWords = {
                "招生訊息",
                "招生資訊",
                "招生公告"
        };

        for (String category : nonScholarshipCategoryWords) {

            if (!title.contains(category)) {

                continue;
            }

            boolean scholarshipInTitle = false;

            for (String word : words) {

                if (title.contains(word)) {

                    scholarshipInTitle = true;
                    break;
                }
            }

            // 避免招生分類頁只因導覽列提到獎學金而被納入結果。

            if (!scholarshipInTitle) {

                return false;
            }
        }

        for (String word : words) {

            if (text.contains(word)) {

                return true;
            }
        }

        return false;
    }

    // ==========================================
    // 17. 分數四捨五入
    // ==========================================

    private double roundScore(double score) {

        return Math.round(score * 10000.0)
                / 10000.0;
    }
}
