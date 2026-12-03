package hk.daymark.clock;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.provider.CalendarContract;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import hk.daymark.clock.data.PhoneCalendarReader;
import hk.daymark.clock.data.Prefs;
import hk.daymark.clock.data.Store;
import hk.daymark.clock.logic.HkOfficial;
import hk.daymark.clock.logic.IcsParser;
import hk.daymark.clock.logic.ImportDiff;
import hk.daymark.clock.model.Source;
import hk.daymark.clock.model.State;
import hk.daymark.clock.system.AlarmScheduler;

public class RefreshJob extends JobService {
    public static final int JOB_NET_PERIODIC = 1001;
    public static final int JOB_PHONE_OBSERVER = 1002;
    public static final int JOB_PHONE_PERIODIC = 1003;

    private static final long PERIOD_NET_MS = 24L * 60 * 60 * 1000L;
    private static final long PERIOD_PHONE_MS = 12L * 60 * 60 * 1000L;
    private static final long PHONE_OBS_DELAY_MS = 3_000L;
    private static final long PHONE_OBS_MAX_DELAY_MS = 30_000L;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    public static void scheduleAll(Context ctx) {
        if (!Store.isUserUnlocked(ctx)) return;
        JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;

        State state = Store.loadState(ctx);
        boolean needNet = false;
        boolean needPhone = false;
        for (Source s : state.sources.values()) {
            if (!s.follow) continue;
            if (Source.KIND_OFFICIAL.equals(s.kind) || Source.KIND_URL.equals(s.kind)) {
                needNet = true;
            } else if (Source.KIND_PHONE.equals(s.kind)) {
                needPhone = true;
            }
        }

        ComponentName comp = new ComponentName(ctx, RefreshJob.class);

        if (needNet) {
            JobInfo info = new JobInfo.Builder(JOB_NET_PERIODIC, comp)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(PERIOD_NET_MS)
                    .setPersisted(true)
                    .build();
            js.schedule(info);
        } else {
            js.cancel(JOB_NET_PERIODIC);
        }

        if (needPhone && PhoneCalendarReader.hasPermission(ctx)) {
            JobInfo obs = new JobInfo.Builder(JOB_PHONE_OBSERVER, comp)
                    .addTriggerContentUri(new JobInfo.TriggerContentUri(
                            CalendarContract.CONTENT_URI,
                            JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                    .setTriggerContentUpdateDelay(PHONE_OBS_DELAY_MS)
                    .setTriggerContentMaxDelay(PHONE_OBS_MAX_DELAY_MS)
                    .build();
            js.schedule(obs);

            JobInfo periodic = new JobInfo.Builder(JOB_PHONE_PERIODIC, comp)
                    .setPeriodic(PERIOD_PHONE_MS)
                    .setPersisted(true)
                    .build();
            js.schedule(periodic);
        } else {
            js.cancel(JOB_PHONE_OBSERVER);
            js.cancel(JOB_PHONE_PERIODIC);
        }
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        if (!Store.isUserUnlocked(this)) {
            return false;
        }
        final int jobId = params.getJobId();
        executor.execute(() -> {
            try {
                if (jobId == JOB_NET_PERIODIC) {
                    refreshNetworkSources();
                } else if (jobId == JOB_PHONE_OBSERVER || jobId == JOB_PHONE_PERIODIC) {
                    refreshPhoneSources();
                    if (jobId == JOB_PHONE_OBSERVER) {
                        scheduleAll(getApplicationContext());
                    }
                }
            } finally {
                jobFinished(params, false);
            }
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }

    private void refreshNetworkSources() {
        Context ctx = Prefs.wrapLocale(this);
        State snapshot = Store.loadState(ctx);
        List<Source> targets = new ArrayList<>();
        for (Source s : snapshot.sources.values()) {
            if (s.follow && (Source.KIND_OFFICIAL.equals(s.kind) || Source.KIND_URL.equals(s.kind))) {
                targets.add(s.copy());
            }
        }
        boolean anyChanged = false;
        for (Source target : targets) {
            long prevUpdated = target.updated;
            if (Source.KIND_OFFICIAL.equals(target.kind)) {
                try {
                    Source latest = HkOfficial.fetchLatestOfficial(System.currentTimeMillis());
                    State current = Store.loadState(ctx);
                    Source live = current.sources.get(target.id);
                    if (live != null && live.follow && live.updated == prevUpdated) {
                        latest.follow = live.follow;
                        current.sources.put(target.id, latest);
                        Store.saveState(ctx, current);
                        anyChanged = true;
                    }
                } catch (HkOfficial.FetchException fe) {
                    recordSourceError(ctx, target.id, prevUpdated, formatFetchError(ctx, fe));
                }
            } else if (Source.KIND_URL.equals(target.kind)) {
                try {
                    String ics = HkOfficial.fetchText(target.location);
                    LocalDate from = LocalDate.parse(target.from);
                    LocalDate to = LocalDate.parse(target.to);
                    TreeMap<String, List<String>> parsed = IcsParser.parse(ics, from, to, ZoneId.systemDefault());

                    State current = Store.loadState(ctx);
                    Source live = current.sources.get(target.id);
                    if (live != null && live.follow && live.updated == prevUpdated
                            && target.location.equals(live.location)) {
                        ImportDiff diff = ImportDiff.compare(live, target.from, target.to, parsed);
                        if (diff.hadOldInRange && parsed.isEmpty()) {
                            live.error = ctx.getString(R.string.error_empty);
                            Store.saveState(ctx, current);
                        } else {
                            ImportDiff.applyToSource(live, target.from, target.to, parsed, System.currentTimeMillis());
                            Store.saveState(ctx, current);
                            anyChanged = true;
                        }
                    }
                } catch (HkOfficial.FetchException fe) {
                    recordSourceError(ctx, target.id, prevUpdated, formatFetchError(ctx, fe));
                } catch (IcsParser.ParseException pe) {
                    recordSourceError(ctx, target.id, prevUpdated, ctx.getString(R.string.error_format));
                } catch (Exception e) {
                    recordSourceError(ctx, target.id, prevUpdated, ctx.getString(R.string.error_read));
                }
            }
        }
        if (anyChanged) {
            AlarmScheduler.reconcile(ctx, false);
        }
    }

    private void refreshPhoneSources() {
        Context ctx = Prefs.wrapLocale(this);
        State snapshot = Store.loadState(ctx);
        List<Source> targets = new ArrayList<>();
        for (Source s : snapshot.sources.values()) {
            if (s.follow && Source.KIND_PHONE.equals(s.kind)) {
                targets.add(s.copy());
            }
        }
        boolean anyChanged = false;
        for (Source target : targets) {
            long prevUpdated = target.updated;
            try {
                LocalDate from = LocalDate.parse(target.from);
                LocalDate to = LocalDate.parse(target.to);
                PhoneCalendarReader.ReadResult res = PhoneCalendarReader.readCalendarDays(
                        ctx, target.location, target.identity, from, to);

                State current = Store.loadState(ctx);
                Source live = current.sources.get(target.id);
                if (live == null || !live.follow || live.updated != prevUpdated
                        || !target.location.equals(live.location) || !target.identity.equals(live.identity)) {
                    continue;
                }
                if (res.ok) {
                    ImportDiff.applyToSource(live, target.from, target.to, res.days, System.currentTimeMillis());
                    Store.saveState(ctx, current);
                    anyChanged = true;
                } else {
                    String err;
                    if ("permission".equals(res.errorKind)) {
                        err = ctx.getString(R.string.paused) + "，" + ctx.getString(R.string.cached);
                    } else if ("missing".equals(res.errorKind)) {
                        err = ctx.getString(R.string.error_calendar_missing) + " " + ctx.getString(R.string.cached);
                    } else {
                        err = ctx.getString(R.string.error_read);
                    }
                    live.error = err;
                    Store.saveState(ctx, current);
                }
            } catch (Exception e) {
                recordSourceError(ctx, target.id, prevUpdated, ctx.getString(R.string.error_read));
            }
        }
        if (anyChanged) {
            AlarmScheduler.reconcile(ctx, false);
        }
    }

    private void recordSourceError(Context ctx, String sourceId, long expectedUpdated, String err) {
        State current = Store.loadState(ctx);
        Source live = current.sources.get(sourceId);
        if (live != null && live.updated == expectedUpdated) {
            live.error = err;
            Store.saveState(ctx, current);
        }
    }

    public static String formatFetchError(Context ctx, HkOfficial.FetchException fe) {
        switch (fe.kind) {
            case INVALID_URL:
                return ctx.getString(R.string.error_url);
            case TIMEOUT:
                return ctx.getString(R.string.error_timeout);
            case SIZE_LIMIT:
                return ctx.getString(R.string.error_size);
            case HTTP_ERROR:
                return "HTTP " + fe.httpCode;
            case FORMAT_ERROR:
                return ctx.getString(R.string.error_format);
            case COVERAGE_ERROR:
                return ctx.getString(R.string.error_coverage);
            default:
                return ctx.getString(R.string.error_read);
        }
    }
}
