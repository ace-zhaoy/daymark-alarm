package hk.daymark.clock.ui;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.Leave;
import hk.daymark.clock.model.Source;
import hk.daymark.clock.model.State;

public interface NavHost {
    Activity activity();

    State state();

    default boolean saveAndReconcile(Predicate<State> edit) {
        return saveAndReconcileKeepingAnchor(null, edit);
    }

    boolean saveAndReconcileKeepingAnchor(Object anchorTag, Predicate<State> edit);

    boolean isCurrentScreen(Screen screen);

    void refreshUi();

    void switchTab(int tabIndex);

    void pushScreen(Screen screen);

    void popScreen();

    void popScreens(int count);

    void openNewAlarm();

    void openEditAlarm(String alarmId);

    void openDayDetail(LocalDate date, String preselectedAlarmId);

    void openHkOfficialDetail();

    void openMyLeaves();

    void openEditLeave(Leave existing, Alarm contextAlarm, Runnable onSaved);

    void openImportChoose(String preselectedAlarmId);

    void openImportUrl(Source existingSource, String preselectedAlarmId);

    void openImportFile(Source existingSource, String preselectedAlarmId);

    void openImportPhone(Source existingSource, String preselectedAlarmId);

    AlarmEditorScreen alarmEditor();

    void openImportPreview(ImportDraft draft);

    void openSourceDetail(String sourceId);

    void launchRingtonePicker(String currentUri, UriCallback cb);

    void launchOpenDocument(UriCallback cb);

    void requestCalendarPermission(Runnable onResult);

    void requestNotificationPermissionIfNeeded();

    void showToast(String msg);

    interface UriCallback {
        void onResult(Uri uri);
    }

    interface Screen {
        View buildView();

        default Bundle saveNavigation() { return null; }

        static Bundle page(String name) {
            Bundle saved = new Bundle();
            saved.putString("page", name);
            return saved;
        }

        default void onResume() {
        }

        default void onPause() {
        }

        default boolean onBackPressed() {
            return false;
        }
    }

    class ImportDraft {
        public boolean refreshOnly;
        public String editorAlarmId;
        public String existingSourceId; // null if new
        public long expectedPrevUpdated;
        public String kind; // url, file, phone
        public String title;
        public String location;
        public String identity;
        public String from;
        public String to;
        public boolean follow;
        public Map<String, List<String>> parsedDays;
        public Set<String> selectedAlarmIds;
        public int popCountOnApply = 2;
    }
}
