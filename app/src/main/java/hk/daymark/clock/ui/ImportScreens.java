package hk.daymark.clock.ui;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import hk.daymark.clock.R;
import hk.daymark.clock.RefreshJob;
import hk.daymark.clock.data.PhoneCalendarReader;
import hk.daymark.clock.logic.HkOfficial;
import hk.daymark.clock.logic.IcsParser;
import hk.daymark.clock.logic.ImportDiff;
import hk.daymark.clock.logic.WorkdayMatcher;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.Source;
import hk.daymark.clock.model.State;

/**
 * All calendar import screens and saved source detail screens:
 * - ImportChooseScreen (21-导入方式)
 * - ImportUrlScreen (22-从网址导入, 40-更新失败)
 * - ImportFileScreen (23-从文件导入)
 * - ImportPhoneScreen (32-从手机日历导入)
 * - ImportPreviewScreen (24-导入预览)
 * - SourceDetailScreen (25-已保存清单, 39-网址订阅详情)
 */
public final class ImportScreens {
    private ImportScreens() {
    }

    private static Bundle sourcePage(String name, Source source, String alarmId) {
        Bundle saved = NavHost.Screen.page(name);
        if (source != null) saved.putString("source", source.id);
        saved.putString("alarm", alarmId);
        return saved;
    }

    private static Bundle formPage(String name, Source existing, String alarmId, String title, String from, String to) {
        Bundle saved = sourcePage(name, existing, alarmId);
        saved.putString("title", title);
        saved.putString("from", from);
        saved.putString("to", to);
        return saved;
    }

    public static NavHost.Screen restore(NavHost host, Bundle saved) {
        String sourceId = saved.getString("source");
        Source source = sourceId == null ? null : host.state().sources.get(sourceId);
        if (sourceId != null && source == null) return null;
        String alarmId = saved.getString("alarm");
        switch (saved.getString("page", "")) {
            case "import": return new ImportChooseScreen(host, alarmId);
            case "source": return new SourceDetailScreen(host, sourceId);
            case "url":
                ImportUrlScreen url = new ImportUrlScreen(host, source, alarmId);
                url.url = saved.getString("url", url.url);
                url.title = saved.getString("title", url.title);
                url.from = saved.getString("from", url.from);
                url.to = saved.getString("to", url.to);
                url.follow = saved.getBoolean("follow", url.follow);
                return url;
            case "phone":
                ImportPhoneScreen phone = new ImportPhoneScreen(host, source, alarmId);
                phone.title = saved.getString("title", phone.title);
                phone.from = saved.getString("from", phone.from);
                phone.to = saved.getString("to", phone.to);
                phone.follow = saved.getBoolean("follow", phone.follow);
                phone.selectedKey = saved.getString("calendar");
                return phone;
            case "file":
                ImportFileScreen file = new ImportFileScreen(host, source, alarmId);
                file.title = saved.getString("title", file.title);
                file.from = saved.getString("from", file.from);
                file.to = saved.getString("to", file.to);
                file.pickedDisplayName = saved.getString("name", "");
                String uri = saved.getString("uri");
                if (uri != null) file.pickedUri = Uri.parse(uri);
                return file;
            default: return null;
        }
    }

    private static String defaultFrom() {
        return LocalDate.now().getYear() + "-01-01";
    }

    private static String defaultTo() {
        return (LocalDate.now().getYear() + 1) + "-12-31";
    }

    private static Set<String> initialAlarmSelection(State state, Source existing, String preselectedAlarmId) {
        Set<String> ids = new LinkedHashSet<>();
        if (existing != null) {
            for (Alarm a : state.alarms) {
                if (a.sources.contains(existing.id)) ids.add(a.id);
            }
        }
        if (preselectedAlarmId != null) {
            ids.add(preselectedAlarmId);
        }
        return ids;
    }

    private static final ExecutorService IO = Executors.newFixedThreadPool(2);

    private abstract static class AsyncScreen implements NavHost.Screen {
        final NavHost host;
        boolean loading;

        AsyncScreen(NavHost host) { this.host = host; }

        <T> void read(Callable<T> task, Consumer<T> success, Consumer<String> failure) {
            if (loading) return;
            loading = true;
            host.refreshUi();
            IO.execute(() -> {
                try {
                    T value = task.call();
                    finish(() -> success.accept(value));
                } catch (Exception e) {
                    Context ctx = host.activity();
                    String message = e instanceof HkOfficial.FetchException
                            ? RefreshJob.formatFetchError(ctx, (HkOfficial.FetchException) e)
                            : ctx.getString(e instanceof IcsParser.ParseException ? R.string.error_format : R.string.error_read);
                    finish(() -> failure.accept(message));
                }
            });
        }

        private void finish(Runnable result) {
            host.activity().runOnUiThread(() -> {
                loading = false;
                if (host.isCurrentScreen(this)) result.run();
            });
        }

        void recordError(Source expected, String message) {
            if (expected == null) { host.refreshUi(); return; }
            host.saveAndReconcile(state -> {
                Source live = state.sources.get(expected.id);
                if (live == null || live.updated != expected.updated) return false;
                live.error = message;
                return true;
            });
        }

        NavHost.ImportDraft preview(Source existing, String preselectedId, String kind, String title,
                                    String location, String identity, String from, String to, boolean follow) {
            NavHost.ImportDraft draft = new NavHost.ImportDraft();
            draft.existingSourceId = existing == null ? null : existing.id;
            draft.expectedPrevUpdated = existing == null ? 0L : existing.updated;
            draft.editorAlarmId = preselectedId;
            draft.kind = kind;
            draft.title = listTitle(title);
            draft.location = location;
            draft.identity = identity;
            draft.from = from;
            draft.to = to;
            draft.follow = follow;
            draft.selectedAlarmIds = initialAlarmSelection(host.state(), existing, preselectedId);
            return draft;
        }

        String listTitle(String title) {
            return title.trim().isEmpty() ? host.activity().getString(R.string.new_list) : title.trim();
        }

        void openPreview(NavHost.ImportDraft draft, Map<String, List<String>> days) {
            draft.parsedDays = days;
            host.openImportPreview(draft);
        }
    }

    private static String calendarReadError(Context ctx, String kind) {
        if ("permission".equals(kind)) return ctx.getString(R.string.error_permission);
        if ("missing".equals(kind)) return ctx.getString(R.string.error_calendar_missing);
        return ctx.getString(R.string.error_read);
    }

    // ---- 21: Import Choose ----

    public static class ImportChooseScreen implements NavHost.Screen {
        private final NavHost host;
        private final String preselectedAlarmId;

        @Override public Bundle saveNavigation() { return sourcePage("import", null, preselectedAlarmId); }

        public ImportChooseScreen(NavHost host, String preselectedAlarmId) {
            this.host = host;
            this.preselectedAlarmId = preselectedAlarmId;
        }

        @Override
        public View buildView() {
            Context ctx = host.activity();
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Ui.PAPER);

            root.addView(Ui.subPageBar(ctx, ctx.getString(R.string.import_title),
                    host::popScreen, 0, null, null));

            ScrollView sv = new ScrollView(ctx);
            LinearLayout col = Ui.contentColumn(ctx);
            sv.addView(col, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.choose_source), null, null));
            LinearLayout card = Ui.cardGroup(ctx);
            Ui.addCardRow(ctx, card, R.drawable.ui_smartphone,
                    ctx.getString(R.string.import_phone), ctx.getString(R.string.phone_hint),
                    null, true, v -> host.openImportPhone(null, preselectedAlarmId));
            Ui.addCardRow(ctx, card, R.drawable.ui_calendar_range,
                    ctx.getString(R.string.import_file), ctx.getString(R.string.file_hint),
                    null, true, v -> host.openImportFile(null, preselectedAlarmId));
            Ui.addCardRow(ctx, card, R.drawable.ui_globe,
                    ctx.getString(R.string.import_url), ctx.getString(R.string.url_hint),
                    null, true, v -> host.openImportUrl(null, preselectedAlarmId));
            col.addView(card);

            root.addView(sv);
            return root;
        }
    }

    // ---- 22 & 40: Import From URL ----

    public static class ImportUrlScreen extends AsyncScreen {
        private final Source existing;
        private final String preselectedAlarmId;
        private String url;
        private String title;
        private String from;
        private String to;
        private boolean follow;
        private String errorMsg = "";

        @Override public Bundle saveNavigation() {
            Bundle saved = formPage("url", existing, preselectedAlarmId, title, from, to);
            saved.putString("url", url);
            saved.putBoolean("follow", follow);
            return saved;
        }

        public ImportUrlScreen(NavHost host, Source existing, String preselectedAlarmId) {
            super(host);
            this.existing = existing;
            this.preselectedAlarmId = preselectedAlarmId;
            if (existing != null) {
                this.url = existing.location;
                this.title = existing.title;
                this.from = !existing.from.isEmpty() ? existing.from : defaultFrom();
                this.to = !existing.to.isEmpty() ? existing.to : defaultTo();
                this.follow = existing.follow;
            } else {
                this.url = "";
                this.title = host.activity().getString(R.string.new_list);
                this.from = defaultFrom();
                this.to = defaultTo();
                this.follow = false;
            }
        }

        @Override
        public View buildView() {
            Context ctx = host.activity();
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Ui.PAPER);

            root.addView(Ui.subPageBar(ctx, ctx.getString(R.string.import_url),
                    host::popScreen, 0, null, null));

            ScrollView sv = new ScrollView(ctx);
            sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            LinearLayout col = Ui.contentColumn(ctx);
            sv.addView(col, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            col.addView(Ui.fieldLabel(ctx, ctx.getString(R.string.url)));
            EditText urlEt = Ui.singleLineInput(ctx, url, "https://", ctx.getString(R.string.url));
            urlEt.addTextChangedListener(new SimpleWatcher(s -> url = s));
            col.addView(urlEt);

            TextView exBtn = Ui.text(ctx, ctx.getString(R.string.url_example), 13, Ui.GREEN, Ui.TF_MEDIUM);
            exBtn.setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 8), Ui.dp(ctx, 4), Ui.dp(ctx, 4));
            exBtn.setClickable(true);
            exBtn.setOnClickListener(v -> {
                url = HkOfficial.SC_ICS_URL;
                host.refreshUi();
            });
            col.addView(exBtn);

            col.addView(Ui.fieldLabel(ctx, ctx.getString(R.string.list_name)));
            EditText nameEt = Ui.singleLineInput(ctx, title, ctx.getString(R.string.new_list), ctx.getString(R.string.list_name));
            nameEt.addTextChangedListener(new SimpleWatcher(s -> title = s));
            col.addView(nameEt);

            col.addView(Ui.fieldLabel(ctx, ctx.getString(R.string.period)));
            LinearLayout periodCard = Ui.cardGroup(ctx);
            Ui.addCardRow(ctx, periodCard, 0, ctx.getString(R.string.start), from, null, true,
                    v -> pickDate(host, from, d -> { from = d; host.refreshUi(); }));
            Ui.addCardRow(ctx, periodCard, 0, ctx.getString(R.string.end), to, null, true,
                    v -> pickDate(host, to, d -> { to = d; host.refreshUi(); }));
            col.addView(periodCard);

            LinearLayout folCard = Ui.cardGroup(ctx);
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            flp.topMargin = Ui.dp(ctx, 10);
            folCard.setLayoutParams(flp);
            Ui.addSwitchRow(ctx, folCard, ctx.getString(R.string.follow),
                    follow ? ctx.getString(R.string.network_period) : ctx.getString(R.string.manual),
                    follow, ctx.getString(R.string.follow), (b, c) -> {
                        follow = c;
                        host.refreshUi();
                    });
            col.addView(folCard);

            LinearLayout info = Ui.noticePanel(ctx, false,
                    ctx.getString(R.string.import_events), ctx.getString(R.string.local_copy));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.topMargin = Ui.dp(ctx, 10);
            info.setLayoutParams(ilp);
            col.addView(info);

            if (!errorMsg.isEmpty()) {
                String titleErr = existing != null ? ctx.getString(R.string.refresh_error) : ctx.getString(R.string.import_error);
                String bodyErr = existing != null ? (errorMsg + " " + ctx.getString(R.string.cached)) : errorMsg;
                LinearLayout errPanel = Ui.noticePanel(ctx, true, titleErr, bodyErr);
                LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                elp.topMargin = Ui.dp(ctx, 10);
                errPanel.setLayoutParams(elp);
                col.addView(errPanel);
            }

            root.addView(sv);

            TextView prevBtn = Ui.primaryButton(ctx,
                    loading ? ctx.getString(R.string.loading) : ctx.getString(R.string.preview_dates),
                    !loading, v -> fetchAndPreview());
            root.addView(Ui.bottomActionBar(ctx, prevBtn));
            return root;
        }

        private void fetchAndPreview() {
            Context ctx = host.activity();
            if (to.compareTo(from) < 0) {
                host.showToast(ctx.getString(R.string.invalid_range));
                return;
            }
            String trimmedUrl = url != null ? url.trim() : "";
            if (!HkOfficial.isValidHttpUrl(trimmedUrl)) {
                errorMsg = ctx.getString(R.string.error_url);
                host.refreshUi();
                return;
            }

            errorMsg = "";
            NavHost.ImportDraft d = preview(existing, preselectedAlarmId, Source.KIND_URL, title, trimmedUrl, "", from, to, follow);
            read(() -> IcsParser.parse(HkOfficial.fetchText(d.location), LocalDate.parse(d.from),
                    LocalDate.parse(d.to), ZoneId.systemDefault()), days -> {
                if (!d.location.equals(url.trim()) || !d.from.equals(from) || !d.to.equals(to)) {
                    host.refreshUi();
                    return;
                }
                if (existing != null && days.isEmpty() && ImportDiff.compare(existing, d.from, d.to, days).hadOldInRange) {
                    errorMsg = ctx.getString(R.string.error_empty);
                    host.refreshUi();
                    return;
                }
                d.title = listTitle(title);
                d.follow = follow;
                openPreview(d, days);
            }, error -> {
                errorMsg = error;
                recordError(existing, error);
            });
        }
    }

    // ---- 23: Import From File ----

    public static class ImportFileScreen extends AsyncScreen {
        private final Source existing;
        private final String preselectedAlarmId;

        private Uri pickedUri = null;
        private String pickedDisplayName = "";
        private String title;
        private String from;
        private String to;
        private String errorMsg = "";

        @Override public Bundle saveNavigation() {
            Bundle saved = formPage("file", existing, preselectedAlarmId, title, from, to);
            saved.putString("name", pickedDisplayName);
            if (pickedUri != null) saved.putString("uri", pickedUri.toString());
            return saved;
        }

        public ImportFileScreen(NavHost host, Source existing, String preselectedAlarmId) {
            super(host);
            this.existing = existing;
            this.preselectedAlarmId = preselectedAlarmId;
            if (existing != null) {
                this.title = existing.title;
                this.from = !existing.from.isEmpty() ? existing.from : defaultFrom();
                this.to = !existing.to.isEmpty() ? existing.to : defaultTo();
            } else {
                this.title = host.activity().getString(R.string.new_list);
                this.from = defaultFrom();
                this.to = defaultTo();
            }
        }

        @Override
        public View buildView() {
            Context ctx = host.activity();
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Ui.PAPER);

            root.addView(Ui.subPageBar(ctx, ctx.getString(R.string.import_file),
                    host::popScreen, 0, null, null));

            ScrollView sv = new ScrollView(ctx);
            sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            LinearLayout col = Ui.contentColumn(ctx);
            sv.addView(col, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            col.addView(Ui.fieldLabel(ctx, ctx.getString(R.string.file)));
            LinearLayout fileCard = Ui.cardGroup(ctx);
            String rowTitle = !pickedDisplayName.isEmpty() ? pickedDisplayName : ctx.getString(R.string.file_pick);
            String rowSub = pickedUri != null ? ctx.getString(R.string.retry) : ".ics";
            Ui.addCardRow(ctx, fileCard, R.drawable.ui_calendar_range, rowTitle, rowSub, null, true,
                    v -> { if (!loading) host.launchOpenDocument(this::acceptDocument); });
            col.addView(fileCard);

            col.addView(Ui.fieldLabel(ctx, ctx.getString(R.string.list_name)));
            EditText nameEt = Ui.singleLineInput(ctx, title, ctx.getString(R.string.new_list), ctx.getString(R.string.list_name));
            nameEt.addTextChangedListener(new SimpleWatcher(s -> title = s));
            col.addView(nameEt);

            col.addView(Ui.fieldLabel(ctx, ctx.getString(R.string.period)));
            LinearLayout periodCard = Ui.cardGroup(ctx);
            Ui.addCardRow(ctx, periodCard, 0, ctx.getString(R.string.start), from, null, true,
                    v -> pickDate(host, from, d -> { from = d; host.refreshUi(); }));
            Ui.addCardRow(ctx, periodCard, 0, ctx.getString(R.string.end), to, null, true,
                    v -> pickDate(host, to, d -> { to = d; host.refreshUi(); }));
            col.addView(periodCard);

            LinearLayout info = Ui.noticePanel(ctx, false,
                    ctx.getString(R.string.import_events), ctx.getString(R.string.local_copy));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.topMargin = Ui.dp(ctx, 10);
            info.setLayoutParams(ilp);
            col.addView(info);

            if (!errorMsg.isEmpty()) {
                String bodyErr = existing != null ? (errorMsg + " " + ctx.getString(R.string.cached)) : errorMsg;
                LinearLayout errPanel = Ui.noticePanel(ctx, true, ctx.getString(R.string.import_error), bodyErr);
                LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                elp.topMargin = Ui.dp(ctx, 10);
                errPanel.setLayoutParams(elp);
                col.addView(errPanel);
            }

            root.addView(sv);

            TextView prevBtn = Ui.primaryButton(ctx, ctx.getString(loading ? R.string.loading : R.string.preview_dates),
                    !loading, v -> parseAndPreview());
            root.addView(Ui.bottomActionBar(ctx, prevBtn));
            return root;
        }

        public void acceptDocument(Uri uri) {
            if (uri == null || !host.isCurrentScreen(this)) return;
            Context ctx = host.activity();
            pickedUri = uri;
            pickedDisplayName = "";
            read(() -> queryFileName(ctx, uri), name -> {
                if (uri.equals(pickedUri)) {
                    pickedDisplayName = name;
                    if (existing == null && !name.isEmpty() && title.equals(ctx.getString(R.string.new_list))) title = name;
                }
                errorMsg = "";
                host.refreshUi();
            }, error -> { errorMsg = error; host.refreshUi(); });
        }

        private void parseAndPreview() {
            Context ctx = host.activity();
            if (pickedUri == null) {
                host.showToast(ctx.getString(R.string.choose_file));
                return;
            }
            if (to.compareTo(from) < 0) {
                host.showToast(ctx.getString(R.string.invalid_range));
                return;
            }
            Uri uri = pickedUri;
            NavHost.ImportDraft d = preview(existing, preselectedAlarmId, Source.KIND_FILE, title,
                    uri.toString(), "", from, to, false);
            read(() -> IcsParser.parse(readUriLimited(ctx, uri), LocalDate.parse(d.from),
                    LocalDate.parse(d.to), ZoneId.systemDefault()), days -> {
                if (!uri.equals(pickedUri) || !d.from.equals(from) || !d.to.equals(to)) {
                    host.refreshUi();
                    return;
                }
                if (existing != null && days.isEmpty() && ImportDiff.compare(existing, d.from, d.to, days).hadOldInRange) {
                    errorMsg = ctx.getString(R.string.error_empty);
                    host.refreshUi();
                    return;
                }
                d.title = listTitle(title);
                openPreview(d, days);
            }, error -> { errorMsg = error; host.refreshUi(); });
        }

        private static String readUriLimited(Context ctx, Uri uri) throws Exception {
            try (InputStream in = ctx.getContentResolver().openInputStream(uri);
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                if (in == null) throw new Exception("Cannot open file");
                byte[] buf = new byte[8192];
                int total = 0;
                int r;
                while ((r = in.read(buf)) != -1) {
                    total += r;
                    if (total > HkOfficial.MAX_BYTES) {
                        throw new HkOfficial.FetchException(HkOfficial.FetchException.Kind.SIZE_LIMIT, "Too large");
                    }
                    out.write(buf, 0, r);
                }
                return out.toString(StandardCharsets.UTF_8.name());
            }
        }

        private static String queryFileName(Context ctx, Uri uri) {
            try (Cursor c = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    String name = c.getString(0);
                    if (name != null && !name.trim().isEmpty()) return name.trim();
                }
            } catch (Exception ignored) {
            }
            String seg = uri.getLastPathSegment();
            return seg != null ? seg : "";
        }
    }

    // ---- 32: Import From Phone Calendar ----

    public static class ImportPhoneScreen extends AsyncScreen {
        private final Source existing;
        private final String preselectedAlarmId;

        private List<PhoneCalendarReader.DeviceCalendar> calendars;
        private boolean listing;
        private String selectedKey;
        private PhoneCalendarReader.DeviceCalendar selectedCal;
        private String title;
        private String from;
        private String to;
        private boolean follow;
        private String errorMsg = "";

        @Override public Bundle saveNavigation() {
            Bundle saved = formPage("phone", existing, preselectedAlarmId, title, from, to);
            saved.putBoolean("follow", follow);
            saved.putString("calendar", selectedCal == null ? selectedKey : selectedCal.id + "\n" + selectedCal.identity());
            return saved;
        }

        public ImportPhoneScreen(NavHost host, Source existing, String preselectedAlarmId) {
            super(host);
            this.existing = existing;
            this.preselectedAlarmId = preselectedAlarmId;
            if (existing != null) {
                this.title = existing.title;
                this.from = !existing.from.isEmpty() ? existing.from : defaultFrom();
                this.to = !existing.to.isEmpty() ? existing.to : defaultTo();
                this.follow = existing.follow;
            } else {
                this.title = "";
                this.from = defaultFrom();
                this.to = defaultTo();
                this.follow = false;
            }
        }

        @Override
        public View buildView() {
            Context ctx = host.activity();
            boolean hasPerm = PhoneCalendarReader.hasPermission(ctx);

            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Ui.PAPER);

            root.addView(Ui.subPageBar(ctx, ctx.getString(R.string.import_phone),
                    host::popScreen, 0, null, null));

            ScrollView sv = new ScrollView(ctx);
            sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            LinearLayout col = Ui.contentColumn(ctx);
            sv.addView(col, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            if (!hasPerm) {
                calendars = null;
                col.addView(Ui.noticePanel(ctx, true,
                        ctx.getString(R.string.required_calendar), ctx.getString(R.string.phone_perm)));
                root.addView(sv);
                TextView authBtn = Ui.primaryButton(ctx, ctx.getString(R.string.authorize), true,
                        v -> host.requestCalendarPermission(host::refreshUi));
                root.addView(Ui.bottomActionBar(ctx, authBtn));
                return root;
            }

            if (calendars == null && !listing) loadCalendars(ctx);
            List<PhoneCalendarReader.DeviceCalendar> cals = calendars == null ? java.util.Collections.emptyList() : calendars;

            col.addView(Ui.fieldLabel(ctx, ctx.getString(R.string.phone_cal)));
            LinearLayout calCard = Ui.cardGroup(ctx);
            String calTitle = selectedCal != null ? selectedCal.displayName : ctx.getString(R.string.phone_pick);
            String calSub = selectedCal != null ? ctx.getString(R.string.import_events)
                    : (cals.isEmpty() ? ctx.getString(R.string.no_cal) : ctx.getString(R.string.phone_hint));
            Ui.addCardRow(ctx, calCard, R.drawable.ui_smartphone, calTitle, calSub, null, true,
                    v -> showCalendarPicker(cals));
            col.addView(calCard);

            col.addView(Ui.fieldLabel(ctx, ctx.getString(R.string.list_name)));
            EditText nameEt = Ui.singleLineInput(ctx, title, ctx.getString(R.string.new_list), ctx.getString(R.string.list_name));
            nameEt.addTextChangedListener(new SimpleWatcher(s -> title = s));
            col.addView(nameEt);

            col.addView(Ui.fieldLabel(ctx, ctx.getString(R.string.period)));
            LinearLayout periodCard = Ui.cardGroup(ctx);
            Ui.addCardRow(ctx, periodCard, 0, ctx.getString(R.string.start), from, null, true,
                    v -> pickDate(host, from, d -> { from = d; host.refreshUi(); }));
            Ui.addCardRow(ctx, periodCard, 0, ctx.getString(R.string.end), to, null, true,
                    v -> pickDate(host, to, d -> { to = d; host.refreshUi(); }));
            col.addView(periodCard);

            LinearLayout folCard = Ui.cardGroup(ctx);
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            flp.topMargin = Ui.dp(ctx, 10);
            folCard.setLayoutParams(flp);
            Ui.addSwitchRow(ctx, folCard, ctx.getString(R.string.follow),
                    ctx.getString(R.string.phone_hint),
                    follow, ctx.getString(R.string.follow), (b, c) -> follow = c);
            col.addView(folCard);

            LinearLayout info = Ui.noticePanel(ctx, false,
                    ctx.getString(R.string.import_events), ctx.getString(R.string.local_copy));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.topMargin = Ui.dp(ctx, 10);
            info.setLayoutParams(ilp);
            col.addView(info);

            if (!errorMsg.isEmpty()) {
                LinearLayout errPanel = Ui.noticePanel(ctx, true, ctx.getString(R.string.import_error), errorMsg);
                LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                elp.topMargin = Ui.dp(ctx, 10);
                errPanel.setLayoutParams(elp);
                col.addView(errPanel);
            }

            root.addView(sv);

            TextView prevBtn = Ui.primaryButton(ctx, ctx.getString(loading || listing ? R.string.loading : R.string.preview_dates),
                    !loading && !listing, v -> readAndPreview());
            root.addView(Ui.bottomActionBar(ctx, prevBtn));
            return root;
        }

        private void loadCalendars(Context ctx) {
            listing = true;
            IO.execute(() -> {
                List<PhoneCalendarReader.DeviceCalendar> found = PhoneCalendarReader.listCalendars(ctx);
                host.activity().runOnUiThread(() -> {
                    listing = false;
                    if (!host.isCurrentScreen(this)) return;
                    calendars = found;
                    if (selectedKey == null && existing != null) selectedKey = existing.location + "\n" + existing.identity;
                    if (selectedKey != null) {
                        for (PhoneCalendarReader.DeviceCalendar cal : found) {
                            if (selectedKey.equals(cal.id + "\n" + cal.identity())) selectedCal = cal;
                        }
                    } else if (!found.isEmpty() && selectedCal == null) {
                        selectedCal = found.get(0);
                        if (title.isEmpty()) title = selectedCal.displayName;
                    }
                    host.refreshUi();
                });
            });
        }

        private void showCalendarPicker(List<PhoneCalendarReader.DeviceCalendar> cals) {
            Context ctx = host.activity();
            if (cals.isEmpty()) {
                host.showToast(ctx.getString(R.string.no_cal));
                return;
            }
            String[] names = new String[cals.size()];
            for (int i = 0; i < cals.size(); i++) {
                PhoneCalendarReader.DeviceCalendar dc = cals.get(i);
                names[i] = dc.displayName + (!dc.accountName.isEmpty() ? " (" + dc.accountName + ")" : "");
            }
            new AlertDialog.Builder(ctx)
                    .setTitle(R.string.phone_pick)
                    .setItems(names, (d, which) -> {
                        selectedCal = cals.get(which);
                        if (existing == null) title = selectedCal.displayName;
                        host.refreshUi();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }

        private void readAndPreview() {
            Context ctx = host.activity();
            if (selectedCal == null) {
                host.showToast(ctx.getString(R.string.choose_phone));
                return;
            }
            if (to.compareTo(from) < 0) {
                host.showToast(ctx.getString(R.string.invalid_range));
                return;
            }
            NavHost.ImportDraft d = preview(existing, preselectedAlarmId, Source.KIND_PHONE,
                    title.trim().isEmpty() ? selectedCal.displayName : title, String.valueOf(selectedCal.id),
                    selectedCal.identity(), from, to, follow);
            read(() -> PhoneCalendarReader.readCalendarDays(ctx, d.location, d.identity, LocalDate.parse(d.from),
                    LocalDate.parse(d.to)), result -> {
                if (!d.from.equals(from) || !d.to.equals(to) || !d.location.equals(String.valueOf(selectedCal.id))) {
                    host.refreshUi();
                    return;
                }
                if (result.ok) {
                    d.title = listTitle(title.trim().isEmpty() ? selectedCal.displayName : title);
                    d.follow = follow;
                    openPreview(d, result.days);
                } else {
                    errorMsg = calendarReadError(ctx, result.errorKind);
                    host.refreshUi();
                }
            }, error -> { errorMsg = error; host.refreshUi(); });
        }
    }

    // ---- 24: Import Preview ----

    public static class ImportPreviewScreen implements NavHost.Screen {
        private final NavHost host;
        private final NavHost.ImportDraft draft;
        private final Set<String> changedSelections = new LinkedHashSet<>();

        public ImportPreviewScreen(NavHost host, NavHost.ImportDraft draft) {
            this.host = host;
            this.draft = draft;
        }

        @Override
        public View buildView() {
            Context ctx = host.activity();
            State state = host.state();
            Source existing = draft.existingSourceId != null ? state.sources.get(draft.existingSourceId) : null;
            ImportDiff diff = ImportDiff.compare(existing, draft.from, draft.to, draft.parsedDays);

            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Ui.PAPER);

            root.addView(Ui.subPageBar(ctx, ctx.getString(R.string.import_preview),
                    host::popScreen, 0, null, null));

            ScrollView sv = new ScrollView(ctx);
            sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            LinearLayout col = Ui.contentColumn(ctx);
            sv.addView(col, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Header mint card
            String countStr = diff.makeupDays > 0
                    ? ctx.getString(R.string.rest_work_count, diff.holidayDays, diff.makeupDays)
                    : ctx.getString(R.string.days_count, diff.holidayDays);
            String hdrSub = draft.from + " — " + draft.to + " · " + countStr;
            col.addView(Ui.noticePanel(ctx, false, draft.title, hdrSub));

            // "日期清单" + diff summary + rows
            col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.dates), null, null));
            LinearLayout diffCard = Ui.cardGroup(ctx);
            String diffTitle = ctx.getString(R.string.added) + " " + diff.added + " · "
                    + ctx.getString(R.string.removed) + " " + diff.removed;
            String diffSub = ctx.getString(R.string.changed) + " " + diff.changed + " · "
                    + ctx.getString(R.string.retained) + " " + diff.retained;
            Ui.addCardRow(ctx, diffCard, R.drawable.ui_calendar_check_2, diffTitle, diffSub, null, false, null);

            if (diff.rows.isEmpty()) {
                Ui.addCardRow(ctx, diffCard, 0, ctx.getString(R.string.no_days), null, null, false, null);
            } else {
                for (ImportDiff.Row r : diff.rows) {
                    String changeTag;
                    switch (r.kind) {
                        case ADDED: changeTag = ctx.getString(R.string.added); break;
                        case REMOVED: changeTag = ctx.getString(R.string.removed); break;
                        case CHANGED: changeTag = ctx.getString(R.string.changed); break;
                        default: changeTag = ctx.getString(R.string.retained); break;
                    }
                    String typeTag = r.makeup ? ctx.getString(R.string.makeup_ring) : ctx.getString(R.string.holiday_skip);
                    String line = r.date + "  " + changeTag + " · " + typeTag + " · " + TextUtils.join("、", r.titles);
                    Ui.addCardRow(ctx, diffCard, 0, line, null, null, false, null);
                }
            }
            col.addView(diffCard);

            // "适用闹钟"
            List<Alarm> sorted = state.sortedAlarms();
            AlarmEditorScreen editor = host.alarmEditor();
            if (editor != null && editor.draftAlarm().id.equals(draft.editorAlarmId)) {
                sorted.removeIf(a -> a.id.equals(draft.editorAlarmId));
                sorted.add(editor.draftAlarm());
                sorted.sort(java.util.Comparator.comparingInt(a -> a.hour * 60 + a.minute));
            }
            col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.applies), null, null));
            if (sorted.isEmpty()) {
                col.addView(Ui.noticePanel(ctx, false, null, ctx.getString(R.string.without_alarm)));
            } else {
                LinearLayout alCard = Ui.cardGroup(ctx);
                for (Alarm a : sorted) {
                    if (existing != null && !changedSelections.contains(a.id) && !a.id.equals(draft.editorAlarmId)) {
                        if (a.sources.contains(existing.id)) draft.selectedAlarmIds.add(a.id);
                        else draft.selectedAlarmIds.remove(a.id);
                    }
                    boolean chk = draft.selectedAlarmIds.contains(a.id);
                    Ui.addCheckRow(ctx, alCard, Ui.alarmLabel(ctx, a),
                            Ui.formatTime(ctx, a.hour, a.minute), chk, true, (btn, isChecked) -> {
                                changedSelections.add(a.id);
                                if (isChecked) draft.selectedAlarmIds.add(a.id);
                                else draft.selectedAlarmIds.remove(a.id);
                            });
                }
                col.addView(alCard);
            }

            root.addView(sv);

            TextView applyBtn = Ui.primaryButton(ctx, ctx.getString(R.string.apply_import), true,
                    v -> attemptApply(diff));
            root.addView(Ui.bottomActionBar(ctx, applyBtn));
            return root;
        }

        private void attemptApply(ImportDiff diff) {
            Context ctx = host.activity();
            State st = host.state();
            if (draft.existingSourceId != null) {
                Source live = st.sources.get(draft.existingSourceId);
                if (live == null) {
                    host.showToast(ctx.getString(R.string.source_gone));
                    host.popScreen();
                    return;
                }
                if (live.updated != draft.expectedPrevUpdated) {
                    host.showToast(ctx.getString(R.string.stale));
                    host.popScreen();
                    return;
                }
                if (diff.hadOldInRange && (draft.parsedDays == null || draft.parsedDays.isEmpty())) {
                    new AlertDialog.Builder(ctx)
                            .setTitle(R.string.confirmation)
                            .setMessage(R.string.empty_replace)
                            .setPositiveButton(R.string.apply_import, (d, w) -> commitApply())
                            .setNegativeButton(R.string.cancel, null)
                            .show();
                    return;
                }
            }
            commitApply();
        }

        private void commitApply() {
            Context ctx = host.activity();
            Source newSource = new Source();
            String targetId = draft.existingSourceId == null ? newSource.id : draft.existingSourceId;
            boolean saved = host.saveAndReconcile(st -> {
                Source target = draft.existingSourceId == null ? newSource : st.sources.get(targetId);
                if (target == null || target.updated != draft.expectedPrevUpdated) return false;
                if (!draft.refreshOnly) {
                    target.kind = draft.kind;
                    target.title = draft.title;
                    target.location = draft.location;
                    target.identity = draft.identity;
                    target.follow = draft.follow;
                }
                ImportDiff.applyToSource(target, draft.from, draft.to, draft.parsedDays, System.currentTimeMillis());
                st.sources.put(targetId, target);
                for (Alarm a : st.alarms) {
                    if (draft.existingSourceId != null && !changedSelections.contains(a.id) && !a.id.equals(draft.editorAlarmId)) continue;
                    boolean changed = draft.selectedAlarmIds.contains(a.id) ? a.sources.add(targetId) : a.sources.remove(targetId);
                    if (changed) a.scheduleVersion++;
                }
                return true;
            });
            if (!saved) {
                host.showToast(ctx.getString(R.string.stale));
                host.popScreen();
                return;
            }
            AlarmEditorScreen editor = host.alarmEditor();
            if (editor != null && editor.draftAlarm().id.equals(draft.editorAlarmId)) {
                editor.applyImportedSource(targetId, draft.selectedAlarmIds.contains(draft.editorAlarmId));
            }
            RefreshJob.scheduleAll(ctx);
            host.showToast(ctx.getString(R.string.apply_ok));

            // Pop preview (+ import form) and show saved source detail
            host.popScreens(draft.popCountOnApply);
            host.openSourceDetail(targetId);
        }
    }

    // ---- 25 & 39: Saved Source Detail ----

    public static class SourceDetailScreen extends AsyncScreen {
        private final String sourceId;

        @Override public Bundle saveNavigation() {
            Bundle saved = NavHost.Screen.page("source");
            saved.putString("source", sourceId);
            return saved;
        }

        public SourceDetailScreen(NavHost host, String sourceId) {
            super(host);
            this.sourceId = sourceId;
        }

        @Override
        public View buildView() {
            Context ctx = host.activity();
            State state = host.state();
            Source src = state.sources.get(sourceId);

            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Ui.PAPER);

            if (src == null) {
                root.addView(Ui.subPageBar(ctx, ctx.getString(R.string.source_detail), host::popScreen, 0, null, null));
                LinearLayout col = Ui.contentColumn(ctx);
                col.addView(Ui.noticePanel(ctx, true, null, ctx.getString(R.string.source_gone)));
                root.addView(col);
                return root;
            }

            root.addView(Ui.subPageBar(ctx, src.title, host::popScreen,
                    R.drawable.ui_trash_2, ctx.getString(R.string.delete_source),
                    () -> confirmRemove(src)));

            ScrollView sv = new ScrollView(ctx);
            sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            LinearLayout col = Ui.contentColumn(ctx);
            sv.addView(col, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Metadata card
            LinearLayout metaCard = Ui.cardGroup(ctx);
            String kindSub;
            if (Source.KIND_URL.equals(src.kind)) {
                String hostStr = HkOfficial.extractHost(src.location);
                kindSub = !hostStr.isEmpty() ? hostStr : ctx.getString(R.string.url_source);
            } else if (Source.KIND_PHONE.equals(src.kind)) {
                kindSub = ctx.getString(R.string.phone_source);
            } else {
                kindSub = ctx.getString(R.string.file_source);
            }
            Ui.addCardRow(ctx, metaCard, R.drawable.ui_layers, src.title, kindSub, null, false, null);

            int hol = WorkdayMatcher.countHolidayDays(src.days);
            int mk = WorkdayMatcher.countMakeupDays(src.days);
            String rightCount = mk > 0
                    ? ctx.getString(R.string.rest_work_count, hol, mk)
                    : ctx.getString(R.string.days_count, src.days.size());
            TextView rcTv = Ui.text(ctx, rightCount, 12, Ui.MUTED, Ui.TF_REGULAR);
            Ui.addCardRow(ctx, metaCard, 0, ctx.getString(R.string.period),
                    src.from + " — " + src.to, rcTv, false, null);

            Ui.addCardRow(ctx, metaCard, 0, ctx.getString(R.string.updated),
                    Ui.formatUpdatedTime(src.updated), null, false, null);
            col.addView(metaCard);

            // Follow toggle for URL & Phone sources
            if (Source.KIND_URL.equals(src.kind) || Source.KIND_PHONE.equals(src.kind)) {
                LinearLayout folCard = Ui.cardGroup(ctx);
                LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                flp.topMargin = Ui.dp(ctx, 10);
                folCard.setLayoutParams(flp);
                String folSub = Source.KIND_URL.equals(src.kind)
                        ? ctx.getString(R.string.network_period)
                        : (PhoneCalendarReader.hasPermission(ctx) ? ctx.getString(R.string.phone_hint) : ctx.getString(R.string.paused));
                Ui.addSwitchRow(ctx, folCard, ctx.getString(R.string.follow), folSub,
                        src.follow, ctx.getString(R.string.follow), (b, checked) -> {
                            if (host.saveAndReconcile(current -> {
                                Source liveSrc = current.sources.get(sourceId);
                                if (liveSrc == null) return false;
                                liveSrc.follow = checked;
                                return true;
                            })) {
                                RefreshJob.scheduleAll(ctx);
                            }
                        });
                col.addView(folCard);
            }

            // Old importer timed workday prompt
            if (!src.readTimedWorkdays) {
                LinearLayout upg = Ui.noticePanel(ctx, true,
                        ctx.getString(R.string.update_workdays), ctx.getString(R.string.update_workdays_hint));
                LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                ulp.topMargin = Ui.dp(ctx, 10);
                upg.setLayoutParams(ulp);
                col.addView(upg);
            }

            // Error notice if present
            if (src.error != null && !src.error.isEmpty()) {
                LinearLayout errPanel = Ui.noticePanel(ctx, true,
                        ctx.getString(R.string.refresh_error),
                        src.error + " " + ctx.getString(R.string.cached));
                LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                elp.topMargin = Ui.dp(ctx, 10);
                errPanel.setLayoutParams(elp);
                col.addView(errPanel);
            }

            // "适用闹钟" switches
            List<Alarm> sorted = state.sortedAlarms();
            col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.applies), null, null));
            if (sorted.isEmpty()) {
                col.addView(Ui.noticePanel(ctx, false, null, ctx.getString(R.string.no_selection)));
            } else {
                LinearLayout alCard = Ui.cardGroup(ctx);
                for (Alarm a : sorted) {
                    final String alarmId = a.id;
                    Ui.addSwitchRow(ctx, alCard, Ui.alarmLabel(ctx, a),
                            Ui.formatTime(ctx, a.hour, a.minute),
                            a.sources.contains(sourceId), Ui.alarmLabel(ctx, a), (btn, checked) -> {
                                host.saveAndReconcile(current -> {
                                    Alarm live = current.findAlarm(alarmId);
                                    if (live == null) return false;
                                    if (checked) live.sources.add(sourceId);
                                    else live.sources.remove(sourceId);
                                    live.scheduleVersion++;
                                    return true;
                                });
                            });
                }
                col.addView(alCard);
            }

            // Secondary "重新导入" link for URL/Phone (matching 39-网址订阅详情.png)
            if (Source.KIND_URL.equals(src.kind) || Source.KIND_PHONE.equals(src.kind)) {
                TextView reimpLink = Ui.text(ctx, ctx.getString(R.string.reimport), 13, Ui.GREEN, Ui.TF_MEDIUM);
                reimpLink.setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 10), Ui.dp(ctx, 8), Ui.dp(ctx, 4));
                reimpLink.setClickable(true);
                reimpLink.setOnClickListener(v -> {
                    if (Source.KIND_URL.equals(src.kind)) host.openImportUrl(src, null);
                    else host.openImportPhone(src, null);
                });
                col.addView(reimpLink);
            }

            // "日期清单"
            col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.dates), null, null));
            LinearLayout datesCard = Ui.cardGroup(ctx);
            if (src.days.isEmpty()) {
                Ui.addCardRow(ctx, datesCard, 0, ctx.getString(R.string.no_days), null, null, false, null);
            } else {
                for (Map.Entry<String, List<String>> e : src.days.entrySet()) {
                    List<String> titles = e.getValue();
                    boolean isMk = !WorkdayMatcher.hasHoliday(titles) && WorkdayMatcher.hasMakeup(titles);
                    String typeTag = isMk ? ctx.getString(R.string.makeup_ring) : ctx.getString(R.string.holiday_skip);
                    String line = e.getKey() + " · " + typeTag + " · " + TextUtils.join("、", titles);
                    Ui.addCardRow(ctx, datesCard, 0, line, null, null, false, null);
                }
            }
            col.addView(datesCard);

            // Remove source link at bottom of scroll area
            TextView delLink = Ui.text(ctx, ctx.getString(R.string.delete_source), 14, Ui.OCHRE, Ui.TF_MEDIUM);
            delLink.setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 14), Ui.dp(ctx, 8), Ui.dp(ctx, 8));
            delLink.setClickable(true);
            delLink.setOnClickListener(v -> confirmRemove(src));
            col.addView(delLink);

            root.addView(sv);

            // Bottom primary action: "立即刷新" for URL/Phone, "重新导入" for File
            String btnText = Source.KIND_FILE.equals(src.kind)
                    ? ctx.getString(R.string.reimport)
                    : (loading ? ctx.getString(R.string.loading) : ctx.getString(R.string.refresh));
            TextView bottomBtn = Ui.primaryButton(ctx, btnText, !loading, v -> {
                if (Source.KIND_FILE.equals(src.kind)) {
                    host.openImportFile(src, null);
                } else if (Source.KIND_URL.equals(src.kind)) {
                    refreshUrlNow(src);
                } else if (Source.KIND_PHONE.equals(src.kind)) {
                    refreshPhoneNow(src);
                }
            });
            root.addView(Ui.bottomActionBar(ctx, bottomBtn));
            return root;
        }

        private void refreshUrlNow(Source src) {
            Context ctx = host.activity();
            NavHost.ImportDraft d = preview(src, null, src.kind, src.title, src.location, src.identity,
                    src.from.isEmpty() ? defaultFrom() : src.from, src.to.isEmpty() ? defaultTo() : src.to, src.follow);
            d.refreshOnly = true;
            read(() -> IcsParser.parse(HkOfficial.fetchText(d.location), LocalDate.parse(d.from),
                    LocalDate.parse(d.to), ZoneId.systemDefault()), days -> {
                if (days.isEmpty() && ImportDiff.compare(src, d.from, d.to, days).hadOldInRange) {
                    recordError(src, ctx.getString(R.string.error_empty));
                } else openPreview(d, days);
            }, error -> recordError(src, error));
        }

        private void refreshPhoneNow(Source src) {
            Context ctx = host.activity();
            if (!PhoneCalendarReader.hasPermission(ctx)) {
                host.requestCalendarPermission(host::refreshUi);
                return;
            }
            NavHost.ImportDraft d = preview(src, null, src.kind, src.title, src.location, src.identity,
                    src.from.isEmpty() ? defaultFrom() : src.from, src.to.isEmpty() ? defaultTo() : src.to, src.follow);
            d.refreshOnly = true;
            read(() -> PhoneCalendarReader.readCalendarDays(ctx, d.location, d.identity, LocalDate.parse(d.from),
                    LocalDate.parse(d.to)), result -> {
                if (result.ok) openPreview(d, result.days);
                else recordError(src, calendarReadError(ctx, result.errorKind));
            }, error -> recordError(src, error));
        }

        private void confirmRemove(Source src) {
            Context ctx = host.activity();
            new AlertDialog.Builder(ctx)
                    .setTitle(R.string.delete_source)
                    .setMessage(src.title)
                    .setPositiveButton(R.string.confirm_delete, (d, w) -> {
                        host.saveAndReconcile(st -> {
                            if (st.sources.remove(src.id) == null) return false;
                            for (Alarm a : st.alarms) if (a.sources.remove(src.id)) a.scheduleVersion++;
                            return true;
                        });
                        RefreshJob.scheduleAll(ctx);
                        host.showToast(ctx.getString(R.string.list_deleted));
                        host.popScreen();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }
    }

    private static void pickDate(NavHost host, String current, java.util.function.Consumer<String> cb) {
        LocalDate d = LocalDate.now();
        try {
            d = LocalDate.parse(current);
        } catch (Exception ignored) {
        }
        new DatePickerDialog(host.activity(), (view, y, m, day) ->
                cb.accept(LocalDate.of(y, m + 1, day).toString()),
                d.getYear(), d.getMonthValue() - 1, d.getDayOfMonth()).show();
    }

    private static class SimpleWatcher implements TextWatcher {
        private final java.util.function.Consumer<String> cb;
        SimpleWatcher(java.util.function.Consumer<String> cb) { this.cb = cb; }
        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
        @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
        @Override public void afterTextChanged(Editable s) { cb.accept(s.toString()); }
    }
}
