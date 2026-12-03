package hk.daymark.clock.model;

/**
 * Remote release manifest parsed from latest.json.
 */
public class UpdateInfo {
    public int versionCode;
    public String versionName;
    public String releasedAt;
    public int minSdk;
    public long sizeBytes;
    public String sha256;
    public String apkUrl;
    public String releaseUrl;
    public String notes;
    public String notesHant;

    public String localizedNotes(boolean traditional) {
        if (traditional && notesHant != null && !notesHant.trim().isEmpty()) {
            return notesHant.trim();
        }
        return notes != null ? notes.trim() : "";
    }
}
