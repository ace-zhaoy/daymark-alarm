package hk.daymark.clock;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.function.Predicate;
import java.util.ArrayDeque;
import java.util.Deque;

import hk.daymark.clock.data.Prefs;
import hk.daymark.clock.data.Store;
import hk.daymark.clock.logic.DateRules;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.Leave;
import hk.daymark.clock.model.Source;
import hk.daymark.clock.model.State;
import hk.daymark.clock.system.AlarmScheduler;
import hk.daymark.clock.system.AppUpdater;
import hk.daymark.clock.ui.AlarmEditorScreen;
import hk.daymark.clock.ui.AlarmsTab;
import hk.daymark.clock.ui.CalendarTab;
import hk.daymark.clock.ui.HolidaysTab;
import hk.daymark.clock.ui.ImportScreens;
import hk.daymark.clock.ui.NavHost;
import hk.daymark.clock.ui.ScrollRestoreMath;
import hk.daymark.clock.ui.SettingsTab;
import hk.daymark.clock.ui.Ui;

public class MainActivity extends Activity implements NavHost {
    private static final int REQ_RINGTONE = 301;
    private static final int REQ_OPEN_DOC = 302;
    private static final int REQ_PERM_CALENDAR = 401;
    private static final int REQ_PERM_NOTIF = 402;
    private static final String KEY_TAB = "tab";

    private FrameLayout pageHost;
    private LinearLayout bottomNav;
    private State state;
    private int currentTab = 0;

    private static final class ScreenEntry {
        final Screen screen;
        int scrollY;

        ScreenEntry(Screen screen) {
            this.screen = screen;
        }
    }

    private final CalendarTab calendarTab = new CalendarTab();
    private final Deque<ScreenEntry> backStack = new ArrayDeque<>();
    private final int[] tabScrollY = new int[4];

    private String lastRootSignature = null;
    private int lastBottomNavTab = -1;

    private UriCallback pendingRingtoneCb;
    private UriCallback pendingDocCb;
    private Runnable pendingCalPermCb;

    private final BroadcastReceiver uiTickReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String act = intent.getAction();
            if (Intent.ACTION_TIME_TICK.equals(act)) {
                AlarmScheduler.reconcile(MainActivity.this, false);
                if (backStack.isEmpty()) refreshRoot(Store.loadState(MainActivity.this));
            } else if (AlarmScheduler.ACTION_ACTIVE_CHANGED.equals(act)) {
                State fresh = Store.loadState(MainActivity.this);
                if (backStack.isEmpty()) refreshRoot(fresh);
                else {
                    state = fresh;
                    renderPreservingScroll(null);
                }
            }
        }
    };

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(Prefs.wrapLocale(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            currentTab = savedInstanceState.getInt(KEY_TAB, 0);
        }

        AlarmScheduler.ensureNotificationChannel(this);
        // Cold start forces re-registration in case OS force-stopped the app
        AlarmScheduler.reconcile(this, savedInstanceState == null);
        state = Store.loadState(this);
        RefreshJob.scheduleAll(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.PAPER);
        root.setFitsSystemWindows(true);

        pageHost = new FrameLayout(this);
        pageHost.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(pageHost);

        bottomNav = new LinearLayout(this);
        bottomNav.setOrientation(LinearLayout.VERTICAL);
        bottomNav.setBackgroundColor(Ui.PAPER);
        root.addView(bottomNav, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
        restoreNavigation(savedInstanceState);
        render();
        int scroll = backStack.isEmpty() ? tabScrollY[currentTab] : backStack.peek().scrollY;
        applyScrollBeforeDraw(scroll, null, null);
        if (savedInstanceState == null && BuildConfig.ENABLE_IN_APP_UPDATE) {
            AppUpdater.checkOnColdStart(this);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_TIME_TICK);
        f.addAction(AlarmScheduler.ACTION_ACTIVE_CHANGED);
        ContextCompat.registerReceiver(this, uiTickReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    protected void onResume() {
        super.onResume();
        AlarmScheduler.reconcile(this, false);
        AppUpdater.resumePendingInstallIfAllowed(this);
        State fresh = Store.loadState(this);
        if (!backStack.isEmpty()) {
            state = fresh;
            backStack.peek().screen.onResume();
            renderPreservingScroll(null);
        } else {
            refreshRoot(fresh);
        }
    }

    @Override
    protected void onPause() {
        if (!backStack.isEmpty()) {
            backStack.peek().screen.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        try {
            unregisterReceiver(uiTickReceiver);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(KEY_TAB, currentTab);
        captureCurrentScrollY();
        outState.putIntArray("tabScroll", tabScrollY.clone());
        java.util.ArrayList<Bundle> pages = new java.util.ArrayList<>();
        java.util.Iterator<ScreenEntry> entries = backStack.descendingIterator();
        while (entries.hasNext()) {
            ScreenEntry entry = entries.next();
            Bundle saved = entry.screen.saveNavigation();
            if (saved == null) break;
            saved.putInt("scroll", entry.scrollY);
            pages.add(saved);
        }
        outState.putParcelableArrayList("pages", pages);
    }

    private void restoreNavigation(Bundle saved) {
        if (saved == null) return;
        int[] scroll = saved.getIntArray("tabScroll");
        if (scroll != null && scroll.length == tabScrollY.length) System.arraycopy(scroll, 0, tabScrollY, 0, scroll.length);
        java.util.ArrayList<Bundle> pages = saved.getParcelableArrayList("pages");
        if (pages == null) return;
        for (Bundle page : pages) {
            Screen screen = AlarmEditorScreen.restore(this, page);
            if (screen == null) screen = ImportScreens.restore(this, page);
            if (screen == null) break;
            ScreenEntry entry = new ScreenEntry(screen);
            entry.scrollY = page.getInt("scroll");
            backStack.push(entry);
        }
    }

    @Override
    public void onBackPressed() {
        if (!backStack.isEmpty()) {
            Screen top = backStack.peek().screen;
            if (top != null && top.onBackPressed()) {
                return;
            }
            popScreen();
            return;
        }
        if (currentTab != 0) {
            switchTab(0);
            return;
        }
        super.onBackPressed();
    }

    private void refreshRoot(State fresh) {
        if (computeRootSignature(currentTab, fresh).equals(lastRootSignature)) return;
        if (currentTab == 1 && calendarTab.isInteracting()) {
            calendarTab.runWhenIdle(() -> {
                if (backStack.isEmpty() && currentTab == 1) refreshRoot(Store.loadState(this));
            });
            return;
        }
        state = fresh;
        renderPreservingScroll(null);
    }

    private String computeRootSignature(int tab, State st) {
        String base = DateRules.rootDisplaySignature(
                tab,
                st,
                Store.loadTicketBook(this),
                st.storageVersion,
                DateFormat.is24HourFormat(this),
                Instant.now(),
                ZoneId.systemDefault()
        );
        if (tab == 0) {
            return base + "|"
                    + AlarmScheduler.canScheduleExact(this) + "|"
                    + AlarmScheduler.checkLockDisplay(this).name();
        }
        if (tab == 3) {
            return base + "|"
                    + AlarmScheduler.canScheduleExact(this) + "|"
                    + AlarmScheduler.areNotificationsEnabled(this) + "|"
                    + AlarmScheduler.checkLockDisplay(this).name() + "|"
                    + SettingsTab.crescendoSummary(this) + "|"
                    + Prefs.getLang(this);
        }
        return base;
    }

    private static ScrollView findScrollView(View root) {
        if (root == null) return null;
        if (root instanceof ScrollView) return (ScrollView) root;
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                ScrollView found = findScrollView(vg.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static View findViewByAnchorTag(View root, Object anchorTag) {
        if (root == null || anchorTag == null) return null;
        return root.findViewWithTag(anchorTag);
    }

    private static int viewTopRelativeToContent(View target, ScrollView sv) {
        int top = 0;
        View content = sv.getChildCount() > 0 ? sv.getChildAt(0) : sv;
        View cur = target;
        while (cur != null && cur != content && cur != sv) {
            top += cur.getTop();
            ViewParent p = cur.getParent();
            cur = (p instanceof View) ? (View) p : null;
        }
        return top;
    }

    private int currentPageScrollY() {
        if (pageHost.getChildCount() == 0) return 0;
        ScrollView sv = findScrollView(pageHost.getChildAt(0));
        return sv != null ? Math.max(0, sv.getScrollY()) : 0;
    }

    private void captureCurrentScrollY() {
        int y = currentPageScrollY();
        if (!backStack.isEmpty()) {
            backStack.peek().scrollY = y;
        } else if (currentTab >= 0 && currentTab < tabScrollY.length) {
            tabScrollY[currentTab] = y;
        }
    }

    private void applyScrollBeforeDraw(int fallbackScrollY, Object anchorTag, Integer oldAnchorOffset) {
        if (pageHost.getChildCount() == 0) return;
        final ScrollView sv = findScrollView(pageHost.getChildAt(0));
        if (sv == null) return;
        if (fallbackScrollY <= 0 && oldAnchorOffset == null) return;

        final boolean isRoot = backStack.isEmpty();
        final int capturedTab = currentTab;
        final ScreenEntry capturedEntry = isRoot ? null : backStack.peek();

        sv.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                ViewTreeObserver vto = sv.getViewTreeObserver();
                if (vto.isAlive()) {
                    vto.removeOnPreDrawListener(this);
                }
                int contentH = sv.getChildCount() > 0 ? sv.getChildAt(0).getHeight() : 0;
                int viewportH = sv.getHeight();
                int targetY;
                if (anchorTag != null && oldAnchorOffset != null) {
                    View newAnchor = findViewByAnchorTag(sv, anchorTag);
                    if (newAnchor != null) {
                        int newTop = viewTopRelativeToContent(newAnchor, sv);
                        targetY = ScrollRestoreMath.clampScrollY(newTop - oldAnchorOffset, contentH, viewportH);
                    } else {
                        targetY = ScrollRestoreMath.computeFallbackScrollY(fallbackScrollY, contentH, viewportH);
                    }
                } else {
                    targetY = ScrollRestoreMath.computeFallbackScrollY(fallbackScrollY, contentH, viewportH);
                }
                sv.scrollTo(0, targetY);
                if (isRoot && capturedTab >= 0 && capturedTab < tabScrollY.length) {
                    tabScrollY[capturedTab] = targetY;
                } else if (!isRoot && capturedEntry != null) {
                    capturedEntry.scrollY = targetY;
                }
                return true;
            }
        });
    }

    private void renderPreservingScroll(Object anchorTag) {
        int prevScrollY = currentPageScrollY();
        captureCurrentScrollY();
        Integer oldAnchorOffset = null;
        if (prevScrollY > 0 && anchorTag != null && pageHost.getChildCount() > 0) {
            ScrollView oldSv = findScrollView(pageHost.getChildAt(0));
            View oldAnchor = oldSv != null ? findViewByAnchorTag(oldSv, anchorTag) : null;
            if (oldAnchor != null) {
                oldAnchorOffset = viewTopRelativeToContent(oldAnchor, oldSv) - prevScrollY;
            }
        }
        render();
        applyScrollBeforeDraw(prevScrollY, anchorTag, oldAnchorOffset);
    }

    private void ensureBottomNav() {
        if (bottomNav.getChildCount() == 0 || lastBottomNavTab != currentTab) {
            rebuildBottomNav();
            lastBottomNavTab = currentTab;
        }
    }

    private void render() {
        pageHost.removeAllViews();
        if (!backStack.isEmpty()) {
            lastRootSignature = null;
            bottomNav.setVisibility(View.GONE);
            View v = backStack.peek().screen.buildView();
            pageHost.addView(v, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            bottomNav.setVisibility(View.VISIBLE);
            ensureBottomNav();
            View tabView;
            switch (currentTab) {
                case 1:
                    tabView = calendarTab.build(this);
                    break;
                case 2:
                    tabView = HolidaysTab.build(this);
                    break;
                case 3:
                    tabView = SettingsTab.build(this);
                    break;
                case 0:
                default:
                    tabView = AlarmsTab.build(this);
                    break;
            }
            pageHost.addView(tabView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            lastRootSignature = computeRootSignature(currentTab, state());
        }
    }

    private void rebuildBottomNav() {
        bottomNav.removeAllViews();
        View topDiv = new View(this);
        topDiv.setBackgroundColor(Ui.EDGE);
        bottomNav.addView(topDiv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4));

        int[] icons = new int[]{
                R.drawable.ui_alarm_clock,
                R.drawable.ui_calendar_days,
                R.drawable.ui_layers,
                R.drawable.ui_sliders_horizontal
        };
        int[] labels = new int[]{
                R.string.alarms,
                R.string.calendar,
                R.string.sources,
                R.string.settings
        };

        for (int i = 0; i < 4; i++) {
            final int idx = i;
            boolean sel = (idx == currentTab);

            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(Ui.dp(this, 47));
            item.setClickable(true);
            item.setFocusable(true);
            item.setOnClickListener(v -> switchTab(idx));

            FrameLayout pill = new FrameLayout(this);
            if (sel) {
                pill.setBackground(Ui.rounded(this, Ui.MINT, 12));
            }
            ImageView iv = new ImageView(this);
            iv.setImageResource(icons[i]);
            iv.setColorFilter(sel ? Ui.GREEN : Ui.MUTED);
            pill.addView(iv, new FrameLayout.LayoutParams(Ui.dp(this, 19), Ui.dp(this, 19), Gravity.CENTER));
            item.addView(pill, new LinearLayout.LayoutParams(Ui.dp(this, 47), Ui.dp(this, 25)));

            TextView tv = Ui.text(this, getString(labels[i]), 11, sel ? Ui.GREEN : Ui.MUTED,
                    sel ? Ui.TF_MEDIUM : Ui.TF_REGULAR);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = Ui.dp(this, 2);
            tv.setLayoutParams(tlp);
            item.addView(tv);

            row.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        bottomNav.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    // ---- NavHost Implementation ----

    @Override
    public Activity activity() {
        return this;
    }

    @Override
    public State state() {
        if (state == null) state = Store.loadState(this);
        return state;
    }

    @Override
    public boolean saveAndReconcileKeepingAnchor(Object anchorTag, Predicate<State> edit) {
        boolean saved = Store.editState(this, edit);
        if (saved) AlarmScheduler.reconcile(this, false);
        state = Store.loadState(this);
        lastRootSignature = null;
        renderPreservingScroll(anchorTag);
        return saved;
    }

    @Override
    public boolean isCurrentScreen(Screen screen) {
        return !isFinishing() && !isDestroyed() && !backStack.isEmpty() && backStack.peek().screen == screen;
    }

    @Override
    public void refreshUi() {
        lastRootSignature = null;
        renderPreservingScroll(null);
    }

    @Override
    public void switchTab(int tabIndex) {
        if (backStack.isEmpty() && tabIndex == currentTab) {
            if (pageHost.getChildCount() > 0) {
                ScrollView sv = findScrollView(pageHost.getChildAt(0));
                if (sv != null && sv.getScrollY() > 0) {
                    sv.smoothScrollTo(0, 0);
                }
            }
            if (tabIndex >= 0 && tabIndex < tabScrollY.length) {
                tabScrollY[tabIndex] = 0;
            }
            return;
        }
        if (backStack.isEmpty()) {
            captureCurrentScrollY();
        }
        currentTab = tabIndex;
        lastRootSignature = null;
        while (!backStack.isEmpty()) {
            ScreenEntry entry = backStack.pop();
            entry.screen.onPause();
        }
        render();
        int targetY = (tabIndex >= 0 && tabIndex < tabScrollY.length) ? tabScrollY[tabIndex] : 0;
        applyScrollBeforeDraw(targetY, null, null);
    }

    @Override
    public void pushScreen(Screen screen) {
        captureCurrentScrollY();
        if (!backStack.isEmpty()) {
            backStack.peek().screen.onPause();
        }
        backStack.push(new ScreenEntry(screen));
        render();
    }

    @Override
    public void popScreen() {
        popScreens(1);
    }

    @Override
    public void popScreens(int count) {
        for (int i = 0; i < count && !backStack.isEmpty(); i++) {
            ScreenEntry entry = backStack.pop();
            entry.screen.onPause();
        }
        int targetY;
        if (!backStack.isEmpty()) {
            ScreenEntry top = backStack.peek();
            top.screen.onResume();
            targetY = top.scrollY;
        } else {
            targetY = (currentTab >= 0 && currentTab < tabScrollY.length) ? tabScrollY[currentTab] : 0;
        }
        render();
        applyScrollBeforeDraw(targetY, null, null);
    }

    @Override
    public void openNewAlarm() {
        pushScreen(new AlarmEditorScreen(this, null));
    }

    @Override
    public void openEditAlarm(String alarmId) {
        Alarm a = state().findAlarm(alarmId);
        if (a != null) {
            pushScreen(new AlarmEditorScreen(this, a));
        }
    }

    @Override
    public void openDayDetail(LocalDate date, String preselectedAlarmId) {
        pushScreen(new CalendarTab.DayDetailScreen(this, date, preselectedAlarmId));
    }

    @Override
    public void openHkOfficialDetail() {
        pushScreen(new HolidaysTab.HkOfficialDetailScreen(this));
    }

    @Override
    public void openMyLeaves() {
        pushScreen(new HolidaysTab.MyLeavesScreen(this));
    }

    @Override
    public void openEditLeave(Leave existing, Alarm contextAlarm, Runnable onSaved) {
        pushScreen(new HolidaysTab.EditLeaveScreen(this, existing, contextAlarm, onSaved));
    }

    @Override
    public void openImportChoose(String preselectedAlarmId) {
        pushScreen(new ImportScreens.ImportChooseScreen(this, preselectedAlarmId));
    }

    @Override
    public void openImportUrl(Source existingSource, String preselectedAlarmId) {
        pushScreen(new ImportScreens.ImportUrlScreen(this, existingSource, preselectedAlarmId));
    }

    @Override
    public void openImportFile(Source existingSource, String preselectedAlarmId) {
        pushScreen(new ImportScreens.ImportFileScreen(this, existingSource, preselectedAlarmId));
    }

    @Override
    public void openImportPhone(Source existingSource, String preselectedAlarmId) {
        pushScreen(new ImportScreens.ImportPhoneScreen(this, existingSource, preselectedAlarmId));
    }

    @Override
    public AlarmEditorScreen alarmEditor() {
        for (ScreenEntry entry : backStack) {
            if (entry.screen instanceof AlarmEditorScreen) return (AlarmEditorScreen) entry.screen;
        }
        return null;
    }

    @Override
    public void openImportPreview(ImportDraft draft) {
        pushScreen(new ImportScreens.ImportPreviewScreen(this, draft));
    }

    @Override
    public void openSourceDetail(String sourceId) {
        pushScreen(new ImportScreens.SourceDetailScreen(this, sourceId));
    }

    @Override
    public void launchRingtonePicker(String currentUri, UriCallback cb) {
        pendingRingtoneCb = cb;
        Intent intent = new Intent(RingtoneManager.ACTION_RINGTONE_PICKER);
        intent.putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM);
        intent.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true);
        intent.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false);
        if (currentUri != null && !currentUri.isEmpty()) {
            intent.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(currentUri));
        }
        try {
            startActivityForResult(intent, REQ_RINGTONE);
        } catch (Exception e) {
            showToast(getString(R.string.system_unavailable));
        }
    }

    @Override
    public void launchOpenDocument(UriCallback cb) {
        pendingDocCb = cb;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/calendar", "application/ics", "*/*"});
        try {
            startActivityForResult(intent, REQ_OPEN_DOC);
        } catch (Exception e) {
            showToast(getString(R.string.system_unavailable));
        }
    }

    @Override
    public void requestCalendarPermission(Runnable onResult) {
        if (checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) {
            if (onResult != null) onResult.run();
            return;
        }
        pendingCalPermCb = onResult;
        requestPermissions(new String[]{Manifest.permission.READ_CALENDAR}, REQ_PERM_CALENDAR);
    }

    @Override
    public void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_PERM_NOTIF);
            }
        }
    }

    @Override
    public void showToast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_RINGTONE) {
            UriCallback cb = pendingRingtoneCb;
            pendingRingtoneCb = null;
            if (cb == null && alarmEditor() != null) cb = alarmEditor()::acceptTone;
            if (resultCode == RESULT_OK && data != null && cb != null) {
                Uri picked = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
                cb.onResult(picked);
            }
        } else if (requestCode == REQ_OPEN_DOC) {
            UriCallback cb = pendingDocCb;
            pendingDocCb = null;
            if (cb == null && !backStack.isEmpty() && backStack.peek().screen instanceof ImportScreens.ImportFileScreen) {
                cb = ((ImportScreens.ImportFileScreen) backStack.peek().screen)::acceptDocument;
            }
            if (resultCode == RESULT_OK && data != null && cb != null) {
                cb.onResult(data.getData());
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERM_CALENDAR) {
            Runnable cb = pendingCalPermCb;
            pendingCalPermCb = null;
            if (cb != null) cb.run();
        } else if (requestCode == REQ_PERM_NOTIF) {
            renderPreservingScroll(null);
        }
    }
}
