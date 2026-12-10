
package boogle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class Scholarship {

    private String title;
    private String url;
    private String description;
    private String deadline;
    private String eligibility;
    private String amount;
    private double score;

    // 這筆結果底下找到的相關子網頁（顯示在搜尋結果下方）
    private final List<Scholarship> children = new ArrayList<>();

    // 網頁主要內容全文（計算 R 用，不顯示在網頁上）
    private String contentText = "";

    // 分數明細：score = T × R × V × C × Q（× 來源加成）
    private double topicScore;
    private double relevanceScore;
    private double validityScore;
    private double credibilityScore;
    private double qualityScore;

    // 去重：同一筆獎學金被幾個網站提到，以及加成倍數
    private int sourceCount = 1;
    private double sourceBonus = 1.0;
    private final List<String> otherSources = new ArrayList<>();

    // 綜合分數是否包含子頁面（父 80%、子頁面平均 20%）
    private boolean includesChildScore;

    // 是否包含使用者輸入的所有關鍵字
    private boolean queryMatched = true;

    // 是否為獎學金列表頁（例如「校外獎學金公告」）
    private boolean listingPage;

    // 內容是否來自 Tavily 摘要（網頁本身讀不到，例如 PDF）
    private boolean fromSnippet;

    public Scholarship(String title, String url) {
        this.title = title;
        this.url = url;
        this.description = "";
        this.deadline = "";
        this.eligibility = "";
        this.amount = "";
        this.score = 0.0;
    }

    public String getTitle() {
        return title;
    }

    public String getUrl() {
        return url;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getDeadline() {
        return deadline;
    }

    public void setDeadline(String deadline) {
        this.deadline = deadline;
    }

    public String getEligibility() {
        return eligibility;
    }

    public void setEligibility(String eligibility) {
        this.eligibility = eligibility;
    }

    public String getAmount() {
        return amount;
    }

    public void setAmount(String amount) {
        this.amount = amount;
    }

    public double getScore() {
        return score;
    }

    public void setScore(double score) {
        this.score = score;
    }

    public List<Scholarship> getChildren() {
        return Collections.unmodifiableList(children);
    }

    public void addChild(Scholarship child) {
        if (child != null && child != this) {
            children.add(child);
        }
    }

    // 子網頁依分數由高到低排序
    public void sortChildren() {
        children.sort((a, b) -> Double.compare(b.getScore(), a.getScore()));
    }

    public String getContentText() {
        return contentText;
    }

    public void setContentText(String contentText) {
        this.contentText = contentText == null ? "" : contentText;
    }

    public int getContentLength() {
        return contentText.length();
    }

    public double getTopicScore() {
        return topicScore;
    }

    public double getRelevanceScore() {
        return relevanceScore;
    }

    public double getValidityScore() {
        return validityScore;
    }

    public double getCredibilityScore() {
        return credibilityScore;
    }

    public double getQualityScore() {
        return qualityScore;
    }

    // 由 Scorer 一次設定五個因子
    public void setFactorScores(double t, double r, double v,
                                double c, double q) {
        this.topicScore = t;
        this.relevanceScore = r;
        this.validityScore = v;
        this.credibilityScore = c;
        this.qualityScore = q;
    }

    public int getSourceCount() {
        return sourceCount;
    }

    public void setSourceCount(int sourceCount) {
        this.sourceCount = sourceCount;
    }

    public double getSourceBonus() {
        return sourceBonus;
    }

    public void setSourceBonus(double sourceBonus) {
        this.sourceBonus = sourceBonus;
    }

    public List<String> getOtherSources() {
        return Collections.unmodifiableList(otherSources);
    }

    public void addOtherSource(String url) {
        if (url != null && !url.equals(this.url)
                && !otherSources.contains(url)) {
            otherSources.add(url);
        }
    }

    public boolean isIncludesChildScore() {
        return includesChildScore;
    }

    public void setIncludesChildScore(boolean includesChildScore) {
        this.includesChildScore = includesChildScore;
    }

    public boolean isQueryMatched() {
        return queryMatched;
    }

    public void setQueryMatched(boolean queryMatched) {
        this.queryMatched = queryMatched;
    }

    public boolean isFromSnippet() {
        return fromSnippet;
    }

    public void setFromSnippet(boolean fromSnippet) {
        this.fromSnippet = fromSnippet;
    }

    public boolean isListingPage() {
        return listingPage;
    }

    public void setListingPage(boolean listingPage) {
        this.listingPage = listingPage;
    }
}
