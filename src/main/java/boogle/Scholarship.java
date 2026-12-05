
package boogle;

public class Scholarship {

    private String title;
    private String url;
    private String description;
    private String deadline;
    private String eligibility;
    private String amount;
    private double score;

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
}
