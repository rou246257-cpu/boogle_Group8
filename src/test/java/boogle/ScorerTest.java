package boogle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
