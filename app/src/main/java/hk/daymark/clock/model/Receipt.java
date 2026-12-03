package hk.daymark.clock.model;

public class Receipt {
    public String id;
    public String day;
    public String status;
    public int scheduleVersion;

    public Receipt() {
    }

    public Receipt(String id, String day, String status, int scheduleVersion) {
        this.id = id;
        this.day = day;
        this.status = status;
        this.scheduleVersion = scheduleVersion;
    }
}
