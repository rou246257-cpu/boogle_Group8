package boogle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.junit.jupiter.api.Test;

class ScorerTest {

    private final Scorer scorer = new Scorer();

    @Test
    void requestedSchoolResultsRankAheadOfHigherScoringOtherSchools() {
        Scholarship nccu = new Scholarship(
                "陳果夫先生獎學金",
                "https://banking.nccu.edu.tw/zh_tw/News/announcement"
        );
        nccu.setScore(0.1);

        Scholarship otherSchool = new Scholarship(
                "獎學金申請公告",
                "https://example.edu.tw/scholarship"
        );
        otherSchool.setScore(0.8);

        List<Scholarship> ranked = List.of(
                otherSchool,
                nccu
        ).stream()
                .sorted(scorer.rankingComparator("政大金融"))
                .toList();

        assertEquals(nccu, ranked.get(0));
        assertEquals(otherSchool, ranked.get(1));
    }

    @Test
    void generalQueriesStillRankByScore() {
        Scholarship lowerScore = new Scholarship(
                "獎學金甲",
                "https://example.com/a"
        );
        lowerScore.setScore(0.1);

        Scholarship higherScore = new Scholarship(
                "獎學金乙",
                "https://example.com/b"
        );
        higherScore.setScore(0.8);

        List<Scholarship> ranked = List.of(
                lowerScore,
                higherScore
        ).stream()
                .sorted(scorer.rankingComparator("金融"))
                .toList();

        assertEquals(higherScore, ranked.get(0));
        assertEquals(lowerScore, ranked.get(1));
    }

    @Test
    void incidentalDescriptionMentionDoesNotMakeNewsARequestedSchoolMatch() {
        Scholarship nccu = new Scholarship(
                "陳果夫先生獎學金",
                "https://banking.nccu.edu.tw/zh_tw/News/announcement"
        );
        nccu.setScore(0.1);

        Scholarship news = new Scholarship(
                "金融總會獎助學金受惠人數",
                "https://money.udn.com/money/story/5612/9897033"
        );
        news.setDescription("本文提到政大設立國際金融學院。");
        news.setScore(0.8);

        List<Scholarship> ranked = List.of(
                news,
                nccu
        ).stream()
                .sorted(scorer.rankingComparator("政大金融"))
                .toList();

        assertEquals(nccu, ranked.get(0));
        assertEquals(news, ranked.get(1));
    }

    @Test
    void genericSearchRequiresQueryTermsInFullPageText() {
        Scholarship listing = new Scholarship(
                "致新生：獎學金資訊",
                "https://example.edu.tw/scholarships"
        );

        assertFalse(scorer.matchesSearchQuery(
                listing,
                "郁方",
                "本頁列出多項獎學金資訊。"
        ));
        assertTrue(scorer.matchesSearchQuery(
                listing,
                "郁方",
                "頁面後段提及郁方教授。"
        ));
    }

    @Test
    void explicitSchoolSearchKeepsBroadResultsForRanking() {
        Scholarship otherSchool = new Scholarship(
                "獎學金申請公告",
                "https://example.edu.tw/scholarship"
        );

        assertTrue(scorer.matchesSearchQuery(
                otherSchool,
                "政大金融",
                "一般獎學金公告。"
        ));
    }

    // ==========================================
    // 頁面日期證據（截止日抓不到時）
    // ==========================================

    private static final DateTimeFormatter SLASH =
            DateTimeFormatter.ofPattern("yyyy/M/d");

    private Scholarship pageWith(String title, String content) {
        Scholarship scholarship = new Scholarship(
                title,
                "https://example.edu.tw/news/1"
        );
        scholarship.setContentText(content);
        scholarship.setDeadline("未提供");
        return scholarship;
    }

    @Test
    void pageWhoseDatesAreAllPastIsTreatedAsLastCycle() {
        LocalDate today = LocalDate.now();
        Scholarship page = pageWith(
                "獎學金申請公告",
                "公告日期：" + today.minusDays(200).format(SLASH) +
                "。說明會於 " + today.minusDays(150).format(SLASH) + " 舉行。"
        );

        assertEquals(0.65, scorer.calculateValidity(page));
    }

    @Test
    void futureDateOnPageKeepsCurrentCycle() {
        LocalDate today = LocalDate.now();
        Scholarship page = pageWith(
                "獎學金申請公告",
                "公告日期：" + today.minusDays(200).format(SLASH) +
                "。面試日期：" + today.plusDays(40).format(SLASH)
        );

        assertEquals(0.85, scorer.calculateValidity(page));
    }

    @Test
    void recentlyPublishedPageIsNotPenalized() {
        Scholarship page = pageWith(
                "獎學金申請公告",
                "發布日期：" +
                LocalDate.now().minusDays(10).format(SLASH)
        );

        assertEquals(0.85, scorer.calculateValidity(page));
    }

    @Test
    void veryOldPageDatesGetLowestValidity() {
        Scholarship page = pageWith(
                "獎學金申請公告",
                "公告日期：" +
                LocalDate.now().minusYears(6).format(SLASH)
        );

        assertEquals(0.10, scorer.calculateValidity(page));
    }

    @Test
    void inferredYearDeadlineIsScoredLikeAConfirmedDeadline() {
        LocalDate today = LocalDate.now();
        DateTimeFormatter format =
                DateTimeFormatter.ofPattern("yyyy年M月d日");
        Scholarship passed = pageWith(
                "獎學金申請公告",
                "公告日期：" + today.minusDays(100).format(SLASH)
        );
        passed.setDeadline(
                today.minusDays(80).format(format) +
                "（推測年份，已截止）"
        );
        Scholarship open = pageWith(
                "獎學金申請公告",
                "公告日期：" + today.minusDays(10).format(SLASH)
        );
        open.setDeadline(
                today.plusDays(20).format(format) + "（推測年份）"
        );

        assertEquals(0.15, scorer.calculateValidity(passed));
        assertEquals(1.0, scorer.calculateValidity(open));
    }

    @Test
    void newerYearInTitleOverridesOlderPageDates() {
        LocalDate today = LocalDate.now();
        Scholarship page = pageWith(
                (today.getYear() + 1) + " 年度獎學金申請公告",
                "公告日期：" + today.minusDays(200).format(SLASH)
        );

        assertEquals(0.85, scorer.calculateValidity(page));
    }

    @Test
    void confirmedDeadlineStillWinsOverPageDates() {
        LocalDate today = LocalDate.now();
        Scholarship page = pageWith(
                "獎學金申請公告",
                "公告日期：" + today.minusYears(3).format(SLASH)
        );
        page.setDeadline(
                today.plusDays(30).format(
                        DateTimeFormatter.ofPattern("yyyy年M月d日")
                )
        );

        assertEquals(1.0, scorer.calculateValidity(page));
    }

    @Test
    void pageWithoutAnyDateKeepsExistingFallback() {
        Scholarship noYear = pageWith(
                "獎學金申請公告",
                "歡迎符合資格的同學申請。"
        );
        Scholarship currentYearTitle = pageWith(
                LocalDate.now().getYear() + " 年獎學金申請公告",
                "歡迎符合資格的同學申請。"
        );

        assertEquals(0.70, scorer.calculateValidity(noYear));
        assertEquals(0.85, scorer.calculateValidity(currentYearTitle));
    }
}
