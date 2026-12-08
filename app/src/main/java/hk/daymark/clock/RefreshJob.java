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
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;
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

    private final Map<Integer, JobParameters> runs = new HashMap<>();
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());

    public static void scheduleAll(Context ctx) {
        scheduleAll(ctx, false);
    }

    private static void scheduleAll(Context ctx, boolean rearmObserver) {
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
            if (js.getPendingJob(JOB_NET_PERIODIC) == null) js.schedule(info);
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
            if (rearmObserver || js.getPendingJob(JOB_PHONE_OBSERVER) == null) js.schedule(obs);

            JobInfo periodic = new JobInfo.Builder(JOB_PHONE_PERIODIC, comp)
                    .setPeriodic(PERIOD_PHONE_MS)
                    .setPersisted(true)
                    .build();
            if (js.getPendingJob(JOB_PHONE_PERIODIC) == null) js.schedule(periodic);
        } else {
            js.cancel(JOB_PHONE_OBSERVER);
            js.cancel(JOB_PHONE_PERIODIC);
        }
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        if (!Store.isUserUnlocked(this)) return false;
        synchronized (Store.class) {
            runs.put(params.getJobId(), params);
        }
        executor.execute(() -> {
            try {
                refreshSources(params);
            } finally {
                main.post(() -> {
                    synchronized (Store.class) {
                        if (!runs.remove(params.getJobId(), params)) return;
                    }
                    // Register the next observer before finishing so Android transfers changes seen during this run.
                    if (params.getJobId() == JOB_PHONE_OBSERVER) scheduleAll(getApplicationContext(), true);
                    jobFinished(params, false);
                });
            }
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        synchronized (Store.class) {
            // Android delivers stop with a fresh parcel for the same job ID.
            runs.remove(params.getJobId());
        }
        return true;
    }

    @Override
    public void onDestroy() {
        synchronized (Store.class) {
            runs.clear();
        }
        executor.shutdownNow();
        super.onDestroy();
    }

    private void refreshSources(JobParameters params) {
        Context ctx = Prefs.wrapLocale(this);
        boolean network = params.getJobId() == JOB_NET_PERIODIC;
        for (Source target : Store.loadState(ctx).sources.values()) {
            if (!target.follow) continue;
            boolean phone = Source.KIND_PHONE.equals(target.kind);
            if (phone == network || Source.KIND_FILE.equals(target.kind)) continue;
            synchronized (Store.class) {
                if (runs.get(params.getJobId()) != params) return;
            }
            try {
                if (Source.KIND_OFFICIAL.equals(target.kind)) {
                    Source latest = HkOfficial.fetchLatestOfficial(System.currentTimeMillis());
                    if (updateSource(ctx, params, target, (state, live) -> {
                        latest.follow = live.follow;
                        state.sources.put(live.id, latest);
                    })) AlarmScheduler.reconcile(ctx, false);
                    continue;
                }
                LocalDate from = LocalDate.parse(target.from);
                LocalDate to = LocalDate.parse(target.to);
                TreeMap<String, List<String>> days;
                if (phone) {
                    PhoneCalendarReader.ReadResult res = PhoneCalendarReader.readCalendarDays(
                            ctx, target.location, target.identity, from, to);
                    if (!res.ok) {
                        String err = ctx.getString(R.string.error_read);
                        if ("permission".equals(res.errorKind)) err = ctx.getString(R.string.paused) + "，" + ctx.getString(R.string.cached);
                        if ("missing".equals(res.errorKind)) err = ctx.getString(R.string.error_calendar_missing) + " " + ctx.getString(R.string.cached);
                        recordError(ctx, params, target, err);
                        continue;
                    }
                    days = res.days;
                } else {
                    days = IcsParser.parse(HkOfficial.fetchText(target.location), from, to, ZoneId.systemDefault());
                    if (days.isEmpty() && ImportDiff.compare(target, target.from, target.to, days).hadOldInRange) {
                        recordError(ctx, params, target, ctx.getString(R.string.error_empty));
                        continue;
                    }
                }
                if (updateSource(ctx, params, target, (state, live) ->
                        ImportDiff.applyToSource(live, target.from, target.to, days, System.currentTimeMillis()))) {
                    AlarmScheduler.reconcile(ctx, false);
                }
            } catch (HkOfficial.FetchException fe) {
                recordError(ctx, params, target, formatFetchError(ctx, fe));
            } catch (IcsParser.ParseException pe) {
                recordError(ctx, params, target, ctx.getString(R.string.error_format));
            } catch (Exception ex) {
                recordError(ctx, params, target, ctx.getString(R.string.error_read));
            }
        }
    }

    private boolean updateSource(Context ctx, JobParameters params, Source target,
                                 BiConsumer<State, Source> update) {
        return Store.editState(ctx, state -> {
            Source live = state.sources.get(target.id);
            if (runs.get(params.getJobId()) != params || live == null || !live.follow
                    || live.updated != target.updated || !target.kind.equals(live.kind)
                    || !target.location.equals(live.location) || !target.identity.equals(live.identity)
                    || !target.from.equals(live.from) || !target.to.equals(live.to)) return false;
            update.accept(state, live);
            return true;
        });
    }

    private void recordError(Context ctx, JobParameters params, Source target, String err) {
        updateSource(ctx, params, target, (state, live) -> live.error = err);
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
