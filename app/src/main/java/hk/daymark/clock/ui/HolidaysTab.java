package hk.daymark.clock.ui;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Context;
import android.graphics.Color;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

import hk.daymark.clock.R;
import hk.daymark.clock.RefreshJob;
import hk.daymark.clock.data.Prefs;
import hk.daymark.clock.data.Store;
import hk.daymark.clock.logic.HkOfficial;
import hk.daymark.clock.logic.LeaveImpact;
import hk.daymark.clock.logic.WorkdayMatcher;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.Leave;
import hk.daymark.clock.model.Source;
import hk.daymark.clock.model.State;
import hk.daymark.clock.model.TicketBook;

/**
 * Holidays tab (18-假期与休假), Hong Kong Official Detail (19-香港官方清单),
 * My Leaves (20-我的休假), and Edit Leave (11-编辑休假, 12-适用范围说明).
 */
public final class HolidaysTab {
    private HolidaysTab() {
    }

    public static View build(NavHost host) {
        Context ctx = host.activity();
        State state = host.state();

        ScrollView sv = new ScrollView(ctx);
        sv.setBackgroundColor(Ui.PAPER);
        LinearLayout col = Ui.contentColumn(ctx);
        sv.addView(col, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Top header with "+" import button
        View plusBtn = Ui.darkSquareActionButton(ctx, R.drawable.ui_plus,
                ctx.getString(R.string.import_title), v -> host.openImportChoose(null));
        col.addView(Ui.rootHeader(ctx, ctx.getString(R.string.sources_title), plusBtn));

        // 1. Dark pine Hong Kong Official Card
        Source hk = state.sources.get(Source.HK_ID);
        LinearLayout hkHero = new LinearLayout(ctx);
        hkHero.setOrientation(LinearLayout.VERTICAL);
        hkHero.setBackground(Ui.rounded(ctx, Ui.PINE, 17));
        hkHero.setPadding(Ui.dp(ctx, 15), Ui.dp(ctx, 14), Ui.dp(ctx, 15), Ui.dp(ctx, 14));
        hkHero.setClickable(true);
        hkHero.setFocusable(true);
        hkHero.setOnClickListener(v -> host.openHkOfficialDetail());

        hkHero.addView(Ui.text(ctx, ctx.getString(R.string.official), 12, Color.parseColor("#CBD7CC"), Ui.TF_MEDIUM));
        TextView hkTitle = Ui.text(ctx, ctx.getString(R.string.hk), 23, Ui.CREAM, Ui.TF_MEDIUM);
        LinearLayout.LayoutParams htlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        htlp.topMargin = Ui.dp(ctx, 4);
        hkTitle.setLayoutParams(htlp);
        hkHero.addView(hkTitle);

        String yearsStr = Ui.formatCoveredYears(hk);
        String hkMeta = (!yearsStr.isEmpty() ? yearsStr + " · " : "") + ctx.getString(R.string.gov);
        TextView hkSub = Ui.text(ctx, hkMeta, 13, Color.parseColor("#CBD7CC"), Ui.TF_REGULAR);
        LinearLayout.LayoutParams hslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hslp.topMargin = Ui.dp(ctx, 4);
        hkSub.setLayoutParams(hslp);
        hkHero.addView(hkSub);

        TextView hkLink = Ui.text(ctx, ctx.getString(R.string.official_dates) + " ›", 13, Ui.GOLD, Ui.TF_MEDIUM);
        LinearLayout.LayoutParams hllp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hllp.topMargin = Ui.dp(ctx, 10);
        hkLink.setLayoutParams(hllp);
        hkHero.addView(hkLink);
        col.addView(hkHero);

        // 2. "我的清单" (My Leaves + imported sources)
        col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.my_lists), null, null));
        LinearLayout myCard = Ui.cardGroup(ctx);
        String sharedSub = state.shared.isEmpty()
                ? ctx.getString(R.string.shareable)
                : ctx.getString(R.string.shareable);
        Ui.addCardRow(ctx, myCard, R.drawable.ui_calendar_heart,
                ctx.getString(R.string.shared), sharedSub,
                null, true, v -> host.openMyLeaves());

        for (Source src : state.sources.values()) {
            if (Source.HK_ID.equals(src.id)) continue;
            int iconRes = Source.KIND_URL.equals(src.kind) ? R.drawable.ui_globe
                    : Source.KIND_PHONE.equals(src.kind) ? R.drawable.ui_smartphone
                    : R.drawable.ui_layers;
            Ui.addCardRow(ctx, myCard, iconRes,
                    src.title, sourceSubtitle(ctx, src),
                    null, true, v -> host.openSourceDetail(src.id));
        }
        col.addView(myCard);

        // 3. "导入假期"
        col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.import_title), null, null));
        LinearLayout impCard = Ui.cardGroup(ctx);
        Ui.addCardRow(ctx, impCard, R.drawable.ui_smartphone,
                ctx.getString(R.string.import_phone), ctx.getString(R.string.phone_hint),
                null, true, v -> host.openImportPhone(null, null));
        Ui.addCardRow(ctx, impCard, R.drawable.ui_calendar_range,
                ctx.getString(R.string.import_file), ctx.getString(R.string.file_hint),
                null, true, v -> host.openImportFile(null, null));
        Ui.addCardRow(ctx, impCard, R.drawable.ui_globe,
                ctx.getString(R.string.import_url), ctx.getString(R.string.url_hint),
                null, true, v -> host.openImportUrl(null, null));
        col.addView(impCard);

        return sv;
    }

    public static String sourceSubtitle(Context ctx, Source src) {
        if (src == null) return "";
        if (src.error != null && !src.error.isEmpty()) {
            return src.error;
        }
        int hol = WorkdayMatcher.countHolidayDays(src.days);
        int mk = WorkdayMatcher.countMakeupDays(src.days);
        if (mk > 0) {
            return ctx.getString(R.string.rest_work_count, hol, mk);
        }
        return ctx.getString(R.string.days_count, src.days.size());
    }

    // ---- Hong Kong Official Detail Screen (19-香港官方清单.png) ----

    public static class HkOfficialDetailScreen implements NavHost.Screen {
        private final NavHost host;
        private int selectedYear;
        private boolean loading = false;
        private String lastError = "";

        public HkOfficialDetailScreen(NavHost host) {
            this.host = host;
            Source hk = host.state().sources.get(Source.HK_ID);
            int curYear = LocalDate.now().getYear();
            if (hk != null && hk.years.contains(curYear)) {
                selectedYear = curYear;
            } else if (hk != null && !hk.years.isEmpty()) {
                selectedYear = hk.years.iterator().next();
            } else {
                selectedYear = curYear;
            }
        }

        @Override
        public View buildView() {
            Context ctx = host.activity();
            State state = host.state();
            Source hk = state.sources.get(Source.HK_ID);
            boolean trad = Prefs.isTraditionalChinese(ctx);

            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Ui.PAPER);

            root.addView(Ui.subPageBar(ctx, ctx.getString(R.string.hk), host::popScreen, 0, null, null));

            ScrollView sv = new ScrollView(ctx);
            sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            LinearLayout col = Ui.contentColumn(ctx);
            sv.addView(col, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Metadata card
            LinearLayout metaCard = Ui.cardGroup(ctx);
            Ui.addCardRow(ctx, metaCard, R.drawable.ui_landmark,
                    ctx.getString(R.string.gov), ctx.getString(R.string.gov), null, false, null);
            Ui.addCardRow(ctx, metaCard, 0,
                    ctx.getString(R.string.coverage), Ui.formatCoveredYears(hk), null, false, null);
            Ui.addCardRow(ctx, metaCard, 0,
                    ctx.getString(R.string.updated),
                    hk != null ? Ui.formatUpdatedTime(hk.updated) : "", null, false, null);
            col.addView(metaCard);

            // Follow official switch
            if (hk != null) {
                LinearLayout folCard = Ui.cardGroup(ctx);
                LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                flp.topMargin = Ui.dp(ctx, 10);
                folCard.setLayoutParams(flp);
                Ui.addSwitchRow(ctx, folCard,
                        ctx.getString(R.string.follow_official), ctx.getString(R.string.network_period),
                        hk.follow, ctx.getString(R.string.follow_official), (btn, checked) -> {
                            if (host.saveAndReconcile(current -> {
                                Source liveHk = current.sources.get(Source.HK_ID);
                                if (liveHk == null) return false;
                                liveHk.follow = checked;
                                return true;
                            })) {
                                RefreshJob.scheduleAll(ctx);
                            }
                        });
                col.addView(folCard);
            }

            // Error notice if any
            String err = !lastError.isEmpty() ? lastError : (hk != null ? hk.error : "");
            if (err != null && !err.isEmpty()) {
                LinearLayout errPanel = Ui.noticePanel(ctx, true,
                        ctx.getString(R.string.refresh_error),
                        err + " " + ctx.getString(R.string.cached));
                LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                elp.topMargin = Ui.dp(ctx, 10);
                errPanel.setLayoutParams(elp);
                col.addView(errPanel);
            }

            // "日期清单" + year chips
            col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.dates), null, null));
            if (hk != null && !hk.years.isEmpty()) {
                LinearLayout yearRow = new LinearLayout(ctx);
                yearRow.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams yrlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                yrlp.bottomMargin = Ui.dp(ctx, 8);
                yearRow.setLayoutParams(yrlp);

                List<Integer> yrs = new ArrayList<>(hk.years);
                for (int i = 0; i < yrs.size(); i++) {
                    final int y = yrs.get(i);
                    boolean sel = (y == selectedYear);
                    TextView chip = Ui.text(ctx, String.valueOf(y), 14,
                            sel ? Ui.CREAM : Ui.GREEN, Ui.TF_MEDIUM);
                    chip.setGravity(Gravity.CENTER);
                    chip.setMinimumHeight(Ui.dp(ctx, 40));
                    chip.setBackground(sel
                            ? Ui.rounded(ctx, Ui.GREEN, 12)
                            : Ui.bordered(ctx, Ui.SURFACE, Ui.EDGE, 1, 12));
                    chip.setClickable(true);
                    chip.setOnClickListener(v -> {
                        selectedYear = y;
                        host.refreshUi();
                    });
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    if (i > 0) clp.leftMargin = Ui.dp(ctx, 5);
                    yearRow.addView(chip, clp);
                }
                col.addView(yearRow);

                // Dates list for selectedYear
                LinearLayout datesCard = Ui.cardGroup(ctx);
                String prefix = selectedYear + "-";
                for (Map.Entry<String, List<String>> e : hk.days.entrySet()) {
                    if (!e.getKey().startsWith(prefix)) continue;
                    StringBuilder names = new StringBuilder();
                    for (String sc : e.getValue()) {
                        if (names.length() > 0) names.append("、");
                        names.append(HkOfficial.localizeTitle(hk, sc, trad));
                    }
                    Ui.addCardRow(ctx, datesCard, 0, e.getKey() + " · " + names, null, null, false, null);
                }
                if (datesCard.getChildCount() > 0) {
                    col.addView(datesCard);
                }
            }

            root.addView(sv);

            TextView refBtn = Ui.primaryButton(ctx,
                    loading ? ctx.getString(R.string.loading) : ctx.getString(R.string.refresh),
                    !loading, v -> triggerRefresh());
            root.addView(Ui.bottomActionBar(ctx, refBtn));
            return root;
        }

        private void triggerRefresh() {
            Context ctx = host.activity();
            Source original = host.state().sources.get(Source.HK_ID);
            if (original == null) return;
            long expectedUpdated = original.updated;
            loading = true;
            lastError = "";
            host.refreshUi();
            new Thread(() -> {
                try {
                    Source latest = HkOfficial.fetchLatestOfficial(System.currentTimeMillis());
                    host.activity().runOnUiThread(() -> {
                        loading = false;
                        if (!host.isCurrentScreen(this)) return;
                        if (!latest.years.contains(selectedYear) && !latest.years.isEmpty()) {
                            selectedYear = latest.years.iterator().next();
                        }
                        boolean saved = host.saveAndReconcile(current -> {
                            Source cur = current.sources.get(Source.HK_ID);
                            if (cur == null || cur.updated != expectedUpdated) return false;
                            latest.follow = cur.follow;
                            current.sources.put(Source.HK_ID, latest);
                            return true;
                        });
                        host.showToast(ctx.getString(saved ? R.string.refresh_ok : R.string.stale));
                    });
                } catch (HkOfficial.FetchException fe) {
                    String errMsg = RefreshJob.formatFetchError(ctx, fe);
                    host.activity().runOnUiThread(() -> {
                        loading = false;
                        if (!host.isCurrentScreen(this)) return;
                        lastError = errMsg;
                        host.saveAndReconcile(current -> {
                            Source cur = current.sources.get(Source.HK_ID);
                            if (cur == null || cur.updated != expectedUpdated) return false;
                            cur.error = errMsg;
                            return true;
                        });
                    });
                }
            }, "daymark-refresh-official").start();
        }
    }

    // ---- Shared "我的休假" Screen (20-我的休假.png) ----

    public static class MyLeavesScreen implements NavHost.Screen {
        private final NavHost host;

        public MyLeavesScreen(NavHost host) {
            this.host = host;
        }

        @Override
        public View buildView() {
            Context ctx = host.activity();
            State state = host.state();

            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Ui.PAPER);

            root.addView(Ui.subPageBar(ctx, ctx.getString(R.string.shared), host::popScreen,
                    R.drawable.ui_plus, ctx.getString(R.string.add_leave),
                    () -> host.openEditLeave(null, null, host::refreshUi)));

            ScrollView sv = new ScrollView(ctx);
            sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            LinearLayout col = Ui.contentColumn(ctx);
            sv.addView(col, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            col.addView(Ui.noticePanel(ctx, false,
                    ctx.getString(R.string.shared), ctx.getString(R.string.shared_help)));

            // Registered leave ranges
            col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.registered), null, null));
            LinearLayout lvCard = Ui.cardGroup(ctx);
            if (state.shared.isEmpty()) {
                Ui.addCardRow(ctx, lvCard, 0, ctx.getString(R.string.blank_leaves), null, null, false, null);
            } else {
                for (Leave lv : state.shared) {
                    String t = (lv.name != null && !lv.name.trim().isEmpty())
                            ? lv.name.trim() : ctx.getString(R.string.leave_title);
                    Ui.addCardRow(ctx, lvCard, R.drawable.ui_calendar_heart,
                            t, lv.from + " — " + lv.to, null, true,
                            v -> host.openEditLeave(lv, null, host::refreshUi));
                }
            }
            col.addView(lvCard);

            // Applicable alarms switches
            List<Alarm> sorted = state.sortedAlarms();
            if (!sorted.isEmpty()) {
                col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.applies), null, null));
                LinearLayout alCard = Ui.cardGroup(ctx);
                for (Alarm a : sorted) {
                    final String alarmId = a.id;
                    Ui.addSwitchRow(ctx, alCard, Ui.alarmLabel(ctx, a),
                            Ui.formatTime(ctx, a.hour, a.minute),
                            a.usesShared(), Ui.alarmLabel(ctx, a), (btn, checked) -> {
                                host.saveAndReconcile(current -> {
                                    Alarm live = current.findAlarm(alarmId);
                                    if (live == null) return false;
                                    if (checked) live.sources.add(Source.SHARED_ID);
                                    else live.sources.remove(Source.SHARED_ID);
                                    live.scheduleVersion++;
                                    return true;
                                });
                            });
                }
                col.addView(alCard);
            }

            root.addView(sv);

            TextView addBtn = Ui.primaryButton(ctx, ctx.getString(R.string.add_leave), true,
                    v -> host.openEditLeave(null, null, host::refreshUi));
            root.addView(Ui.bottomActionBar(ctx, addBtn));
            return root;
        }
    }

    // ---- Edit / Add Leave Screen (11-编辑休假.png, 12-适用范围说明.png) ----

    public static class EditLeaveScreen implements NavHost.Screen {
        private final NavHost host;
        private final Leave existing;
        private final Alarm contextAlarm; // non-null when opened from an alarm editor
        private final Runnable onSaved;

        private String fromDate;
        private String toDate;
        private String reason;
        private boolean saveToShared;
        private final Leave draftScope;
        private static final ExecutorService PREVIEWS = Executors.newSingleThreadExecutor();
        private Future<?> previewTask;
        private int previewGeneration;
        private LeaveImpact impact;
        private String savedSummary;

        public EditLeaveScreen(NavHost host, Leave existing, Alarm contextAlarm, Runnable onSaved) {
            this.host = host;
            this.existing = existing;
            this.contextAlarm = contextAlarm;
            this.onSaved = onSaved;
            draftScope = existing != null ? existing.copy() : new Leave();
            if (draftScope.alarmChoices == null) draftScope.alarmChoices = new LinkedHashMap<>();
            if (existing == null && contextAlarm != null && !contextAlarm.usesShared()) {
                draftScope.alarmChoices.put(contextAlarm.id, true);
            }
            String today = LocalDate.now().toString();
            if (existing != null) {
                this.fromDate = existing.from;
                this.toDate = existing.to;
                this.reason = existing.name != null ? existing.name : "";
                this.saveToShared = (contextAlarm == null);
            } else {
                this.fromDate = today;
                this.toDate = today;
                this.reason = "";
                this.saveToShared = (contextAlarm == null);
            }
        }

        @Override
        public View buildView() {
            Context ctx = host.activity();
            cancelPreview();
            if (savedSummary != null) return confirmation(ctx);
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Ui.PAPER);

            String title = existing == null ? ctx.getString(R.string.add_leave) : ctx.getString(R.string.edit_leave);
            root.addView(Ui.subPageBar(ctx, title, host::popScreen, 0, null, null));

            ScrollView sv = new ScrollView(ctx);
            sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            LinearLayout col = Ui.contentColumn(ctx);
            sv.addView(col, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Date range
            col.addView(Ui.fieldLabel(ctx, ctx.getString(R.string.range)));
            LinearLayout rangeCard = Ui.cardGroup(ctx);
            Ui.addCardRow(ctx, rangeCard, 0, ctx.getString(R.string.start), fromDate, null, true,
                    v -> pickDate(fromDate, picked -> {
                        fromDate = picked;
                        if (toDate.compareTo(fromDate) < 0) toDate = fromDate;
                        host.refreshUi();
                    }));
            Ui.addCardRow(ctx, rangeCard, 0, ctx.getString(R.string.end), toDate, null, true,
                    v -> pickDate(toDate, picked -> {
                        toDate = picked;
                        host.refreshUi();
                    }));
            col.addView(rangeCard);

            // Reason input
            col.addView(Ui.fieldLabel(ctx, ctx.getString(R.string.reason)));
            EditText reasonEt = Ui.singleLineInput(ctx, reason, "", ctx.getString(R.string.reason));
            reasonEt.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable s) {
                    reason = s.toString();
                }
            });
            col.addView(reasonEt);

            // Scope selector (when entered from an alarm editor)
            if (contextAlarm != null && existing == null) {
                LinearLayout scopeHdr = new LinearLayout(ctx);
                scopeHdr.setOrientation(LinearLayout.HORIZONTAL);
                scopeHdr.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams shlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                shlp.topMargin = Ui.dp(ctx, 14);
                shlp.bottomMargin = Ui.dp(ctx, 6);
                scopeHdr.setLayoutParams(shlp);

                scopeHdr.addView(Ui.text(ctx, ctx.getString(R.string.scope), 17, Ui.INK, Ui.TF_MEDIUM));
                ImageView infoBtn = new ImageView(ctx);
                infoBtn.setImageResource(R.drawable.ui_info);
                infoBtn.setColorFilter(Ui.GREEN);
                infoBtn.setContentDescription(ctx.getString(R.string.scope_help));
                int p6 = Ui.dp(ctx, 6);
                infoBtn.setPadding(p6, p6, p6, p6);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(ctx, 32), Ui.dp(ctx, 32));
                ilp.leftMargin = Ui.dp(ctx, 4);
                infoBtn.setLayoutParams(ilp);
                infoBtn.setOnClickListener(v -> showScopeHelpDialog());
                scopeHdr.addView(infoBtn);
                col.addView(scopeHdr);

                LinearLayout scopeCard = Ui.cardGroup(ctx);
                Ui.addRadioRow(ctx, scopeCard,
                        ctx.getString(R.string.current_alarm),
                        ctx.getString(R.string.only_for, Ui.alarmLabel(ctx, contextAlarm)),
                        !saveToShared, () -> {
                            saveToShared = false;
                            host.refreshUi();
                        });
                Ui.addRadioRow(ctx, scopeCard,
                        ctx.getString(R.string.shared),
                        ctx.getString(R.string.shared_hint),
                        saveToShared, () -> {
                            saveToShared = true;
                            host.refreshUi();
                        });
                col.addView(scopeCard);
            }

            State current = host.state();
            if (saveToShared) {
                col.addView(Ui.fieldLabel(ctx, ctx.getString(R.string.leave_targets)));
                LinearLayout choices = Ui.cardGroup(ctx);
                List<Alarm> alarms = current.sortedAlarms();
                if (contextAlarm != null) {
                    alarms.removeIf(a -> a.id.equals(contextAlarm.id));
                    alarms.add(contextAlarm);
                }
                for (Alarm a : alarms) {
                    final String id = a.id;
                    Ui.addCheckRow(ctx, choices, Ui.alarmLabel(ctx, a),
                            a.enabled ? Ui.formatTime(ctx, a.hour, a.minute) : ctx.getString(R.string.closed),
                            draftScope.appliesTo(a), a.enabled, (b, checked) -> {
                                Alarm live = contextAlarm != null && contextAlarm.id.equals(id) ? contextAlarm : host.state().findAlarm(id);
                                if (live == null) return;
                                if (checked == live.usesShared()) draftScope.alarmChoices.remove(id);
                                else draftScope.alarmChoices.put(id, checked);
                                host.refreshUi();
                            });
                }
                col.addView(choices);
                col.addView(Ui.text(ctx, ctx.getString(R.string.leave_targets_hint), 12, Ui.MUTED, Ui.TF_REGULAR));
            }
            LinearLayout preview = new LinearLayout(ctx);
            col.addView(preview);

            // Delete button if editing existing leave
            if (existing != null) {
                TextView delBtn = Ui.text(ctx, ctx.getString(R.string.delete_leave), 14, Ui.OCHRE, Ui.TF_MEDIUM);
                delBtn.setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 14), Ui.dp(ctx, 4), Ui.dp(ctx, 8));
                delBtn.setClickable(true);
                delBtn.setOnClickListener(v -> deleteLeave());
                col.addView(delBtn);
            }

            root.addView(sv);

            TextView saveBtn = Ui.primaryButton(ctx, ctx.getString(R.string.save_leave), true, v -> saveLeave());
            saveBtn.setEnabled(false);
            root.addView(Ui.bottomActionBar(ctx, saveBtn));
            requestPreview(ctx, current, preview, saveBtn);
            return root;
        }

        private void cancelPreview() {
            previewGeneration++;
            if (previewTask != null) previewTask.cancel(true);
            impact = null;
        }

        @Override public void onPause() {
            cancelPreview();
        }

        private void requestPreview(Context ctx, State current, LinearLayout preview, TextView saveBtn) {
            boolean valid = fromDate.compareTo(toDate) <= 0;
            preview.addView(Ui.noticePanel(ctx, !valid, ctx.getString(R.string.leave_preview),
                    ctx.getString(valid ? R.string.calculating_impact : R.string.invalid_range)));
            if (!valid) return;
            final int generation = previewGeneration;
            Leave scope = draftScope.copy();
            scope.from = fromDate;
            scope.to = toDate;
            boolean shared = saveToShared;
            State snapshot = current.copy();
            TicketBook tickets = Store.loadTicketBook(ctx);
            Alarm editor = contextAlarm == null ? null : contextAlarm.copy();
            previewTask = PREVIEWS.submit(() -> {
                LeaveImpact result = LeaveImpact.calculate(snapshot, tickets, scope, editor, shared, Instant.now(), ZoneId.systemDefault());
                host.activity().runOnUiThread(() -> {
                    if (generation != previewGeneration) return;
                    impact = result;
                    preview.removeAllViews();
                    preview.addView(Ui.noticePanel(ctx, result.total == 0, ctx.getString(R.string.leave_preview), impactText(ctx, result)));
                    saveBtn.setText(shared && result.total == 0 ? R.string.register_leave_only : R.string.save_leave);
                    saveBtn.setEnabled(true);
                });
            });
        }

        private String impactText(Context ctx, LeaveImpact result) {
            StringBuilder text = new StringBuilder(result.total == 0 ? ctx.getString(R.string.leave_no_impact)
                    : ctx.getString(R.string.leave_total, result.total));
            for (LeaveImpact.Row row : result.rows) {
                String label = Ui.alarmLabel(ctx, row.alarm);
                if (row.skipped > 0) {
                    text.append("\n").append(ctx.getString(R.string.leave_skips_alarm, label, row.skipped));
                    if (row.recovery != null) {
                        text.append(" · ").append(ctx.getString(R.string.resumes_at, Ui.formatMonthDayWeekday(ctx, row.recovery.date),
                                Ui.formatTime(ctx, row.recovery.trigger.getHour(), row.recovery.trigger.getMinute())));
                    }
                }
                if (row.ringing > 0) text.append("\n").append(ctx.getString(R.string.leave_keeps_alarm, label, row.ringing));
            }
            return text.toString();
        }

        private View confirmation(Context ctx) {
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Ui.PAPER);
            root.addView(Ui.subPageBar(ctx, ctx.getString(R.string.shared), host::popScreen, 0, null, null));
            ScrollView scroll = new ScrollView(ctx);
            root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            LinearLayout col = Ui.contentColumn(ctx);
            scroll.addView(col);
            col.addView(Ui.noticePanel(ctx, false, ctx.getString(R.string.leave_saved), fromDate + " — " + toDate + "\n" + savedSummary));
            root.addView(Ui.bottomActionBar(ctx, Ui.primaryButton(ctx, ctx.getString(R.string.view_five), true, v -> host.switchTab(0))));
            return root;
        }

        private void showScopeHelpDialog() {
            Context ctx = host.activity();
            String alarmTime = Ui.formatTime(ctx, contextAlarm.hour, contextAlarm.minute);
            String alarmLbl = Ui.alarmLabel(ctx, contextAlarm);
            String msg = ctx.getString(R.string.current_alarm) + "\n"
                    + ctx.getString(R.string.private_help, alarmTime, alarmLbl) + "\n\n"
                    + ctx.getString(R.string.shared) + "\n"
                    + ctx.getString(R.string.shared_help);
            new AlertDialog.Builder(ctx)
                    .setTitle(R.string.scope_help)
                    .setMessage(msg)
                    .setPositiveButton(R.string.done, null)
                    .show();
        }

        private void pickDate(String current, java.util.function.Consumer<String> cb) {
            LocalDate d = LocalDate.now();
            try {
                d = LocalDate.parse(current);
            } catch (Exception ignored) {
            }
            new DatePickerDialog(host.activity(), (view, y, m, day) ->
                    cb.accept(LocalDate.of(y, m + 1, day).toString()),
                    d.getYear(), d.getMonthValue() - 1, d.getDayOfMonth()).show();
        }

        void saveLeave() {
            Context ctx = host.activity();
            if (toDate.compareTo(fromDate) < 0) {
                host.showToast(ctx.getString(R.string.invalid_range));
                return;
            }
            String trimmedReason = reason != null ? reason.trim() : "";
            if (saveToShared) {
                if (contextAlarm == null && impact != null) savedSummary = impactText(ctx, impact);
                boolean saved = host.saveAndReconcile(st -> {
                    Leave target = existing == null ? new Leave(draftScope.id, fromDate, toDate, trimmedReason)
                            : st.findSharedLeave(existing.id);
                    if (target == null) return false;
                    if (existing == null) st.shared.add(target);
                    target.from = fromDate;
                    target.to = toDate;
                    target.name = trimmedReason;
                    target.alarmChoices = new LinkedHashMap<>(draftScope.alarmChoices);
                    return true;
                });
                if (!saved) {
                    host.showToast(ctx.getString(R.string.leave_gone));
                    host.popScreen();
                    return;
                }
            } else if (contextAlarm != null) {
                if (existing != null) {
                    existing.from = fromDate;
                    existing.to = toDate;
                    existing.name = trimmedReason;
                } else {
                    contextAlarm.leaves.add(new Leave(null, fromDate, toDate, trimmedReason));
                }
            }
            if (onSaved != null) onSaved.run();
            if (savedSummary == null) host.popScreen();
        }

        private void deleteLeave() {
            if (existing == null) return;
            if (saveToShared) {
                host.saveAndReconcile(st -> st.shared.removeIf(l -> existing.id.equals(l.id)));
            } else if (contextAlarm != null) {
                contextAlarm.leaves.removeIf(l -> existing.id.equals(l.id));
            }
            if (onSaved != null) onSaved.run();
            host.popScreen();
        }
    }
}
