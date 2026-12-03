package hk.daymark.clock.ui;

import android.content.Context;
import android.graphics.Color;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.LinearSmoothScroller;
import androidx.recyclerview.widget.PagerSnapHelper;
import androidx.recyclerview.widget.RecyclerView;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import hk.daymark.clock.R;
import hk.daymark.clock.logic.DateRules;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.DayEval;

/**
 * Horizontal month-card pager matching 视觉与动效.md & 日历卡片翻月.mp4:
 * - Horizontal padding 14dp each side, top 6dp, bottom 9dp, outer card margin 4dp each side.
 * - Center card: scale 1.0, alpha 1.0, translationY 0, elevation 3dp.
 * - Adjacent card: scaleX 0.955, scaleY 0.935, alpha 0.83, translationY +3dp, elevation 1.2dp.
 * - Pivot on right edge for left card, left edge for right card.
 * - Drag angle ratio > 1.2 hands gesture to horizontal pager; vertical drag yields to ScrollView.
 * - Arrow buttons smoothly decelerate over 280ms (or instant if system animations disabled).
 */
public class MonthPagerView extends RecyclerView {
    private static final int BASE_YEAR = 2000;
    private static final int TOTAL_MONTHS = 1200; // 2000-01 .. 2099-12

    public interface Listener {
        void onMonthChanged(YearMonth ym);
        void onDateClicked(LocalDate date);
        void onTitleClicked(YearMonth current);
    }

    private final LinearLayoutManager layoutManager;
    private final PagerSnapHelper snapHelper;
    private final MonthAdapter adapter;
    private final int touchSlop;
    private float downX, downY;
    private boolean draggingHoriz;

    private hk.daymark.clock.model.State appState;
    private List<Alarm> scopedAlarms;
    private LocalDate today = LocalDate.now();
    private YearMonth currentMonth = YearMonth.now();
    private Listener listener;
    private Runnable onIdleOnce;

    public MonthPagerView(Context context) {
        super(context);
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        int padH = Ui.dp(context, 14);
        setPadding(padH, Ui.dp(context, 6), padH, Ui.dp(context, 9));
        setClipToPadding(false);
        setClipChildren(false);
        setOverScrollMode(OVER_SCROLL_NEVER);

        layoutManager = new LinearLayoutManager(context, HORIZONTAL, false);
        setLayoutManager(layoutManager);

        adapter = new MonthAdapter();
        setAdapter(adapter);

        final float minFlingVelPx = Ui.dpF(context, 500);
        snapHelper = new PagerSnapHelper() {
            @Override
            public int findTargetSnapPosition(LayoutManager lm, int velocityX, int velocityY) {
                View center = findSnapView(lm);
                if (center == null) return RecyclerView.NO_POSITION;
                int pos = lm.getPosition(center);
                if (Math.abs(velocityX) >= minFlingVelPx) {
                    return velocityX > 0
                            ? Math.min(TOTAL_MONTHS - 1, pos + 1)
                            : Math.max(0, pos - 1);
                }
                return pos;
            }
        };
        snapHelper.attachToRecyclerView(this);

        addOnScrollListener(new OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                applyCardTransforms();
            }

            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                if (newState == SCROLL_STATE_IDLE) {
                    View snap = snapHelper.findSnapView(layoutManager);
                    if (snap != null) {
                        int pos = layoutManager.getPosition(snap);
                        YearMonth ym = posToYearMonth(pos);
                        if (!ym.equals(currentMonth)) {
                            currentMonth = ym;
                            if (listener != null) listener.onMonthChanged(ym);
                        }
                    }
                    applyCardTransforms();
                    if (onIdleOnce != null) {
                        Runnable pending = onIdleOnce;
                        onIdleOnce = null;
                        pending.run();
                    }
                }
            }
        });
    }

    public boolean isUserScrolling() {
        return getScrollState() != SCROLL_STATE_IDLE;
    }

    public void runWhenIdle(Runnable action) {
        if (action == null) return;
        if (!isUserScrolling()) {
            action.run();
        } else {
            onIdleOnce = action;
        }
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void bind(hk.daymark.clock.model.State state, List<Alarm> scopedAlarms, LocalDate today, YearMonth month) {
        this.appState = state;
        this.scopedAlarms = scopedAlarms;
        this.today = today;
        this.currentMonth = month;
        adapter.notifyDataSetChanged();
        int targetPos = yearMonthToPos(month);
        layoutManager.scrollToPositionWithOffset(targetPos, 0);
        post(this::applyCardTransforms);
    }

    public void jumpToMonth(YearMonth month, boolean smooth) {
        int pos = yearMonthToPos(month);
        this.currentMonth = month;
        if (smooth && !areAnimationsDisabled()) {
            smoothScrollToMonth(pos);
        } else {
            layoutManager.scrollToPositionWithOffset(pos, 0);
            post(this::applyCardTransforms);
        }
        if (listener != null) listener.onMonthChanged(month);
    }

    private void smoothScrollToMonth(int targetPos) {
        LinearSmoothScroller scroller = new LinearSmoothScroller(getContext()) {
            private final DecelerateInterpolator interp = new DecelerateInterpolator(1.5f);

            @Override
            protected void onTargetFound(View targetView, State state, Action action) {
                int[] snapDist = snapHelper.calculateDistanceToFinalSnap(layoutManager, targetView);
                if (snapDist != null) {
                    int dx = snapDist[0];
                    int dy = snapDist[1];
                    action.update(dx, dy, 280, interp);
                }
            }

            @Override
            protected float calculateSpeedPerPixel(DisplayMetrics displayMetrics) {
                return 100f / displayMetrics.densityDpi;
            }
        };
        scroller.setTargetPosition(targetPos);
        layoutManager.startSmoothScroll(scroller);
    }

    private boolean areAnimationsDisabled() {
        try {
            float scale = Settings.Global.getFloat(
                    getContext().getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            return scale <= 0f;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                draggingHoriz = false;
                break;
            case MotionEvent.ACTION_MOVE:
                float dx = Math.abs(e.getX() - downX);
                float dy = Math.abs(e.getY() - downY);
                if (dx > touchSlop && dx > dy * 1.2f) {
                    draggingHoriz = true;
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                } else if (dy > touchSlop && dy >= dx) {
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(false);
                    }
                    return false;
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                draggingHoriz = false;
                break;
            default:
                break;
        }
        return super.onInterceptTouchEvent(e);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        applyCardTransforms();
    }

    private void applyCardTransforms() {
        int parentCenter = getWidth() / 2;
        if (parentCenter <= 0) return;
        float slotWidth = Math.max(1f, getWidth() - getPaddingLeft() - getPaddingRight());
        float elevCenter = Ui.dpF(getContext(), 3f);
        float elevSide = Ui.dpF(getContext(), 1.2f);
        float tySide = Ui.dpF(getContext(), 3f);

        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            float childCenter = (child.getLeft() + child.getRight()) / 2f;
            float dx = childCenter - parentCenter;
            float t = Math.min(1f, Math.abs(dx) / slotWidth);

            float sx = 1f - (1f - 0.955f) * t;
            float sy = 1f - (1f - 0.935f) * t;
            float alpha = 1f - (1f - 0.83f) * t;
            float ty = tySide * t;
            float elev = elevCenter - (elevCenter - elevSide) * t;

            child.setPivotX(dx < 0 ? child.getWidth() : 0f);
            child.setPivotY(child.getHeight() * 0.5f);
            child.setScaleX(sx);
            child.setScaleY(sy);
            child.setAlpha(alpha);
            child.setTranslationY(ty);
            child.setElevation(elev);

            boolean isCenter = t < 0.25f;
            child.setImportantForAccessibility(isCenter
                    ? IMPORTANT_FOR_ACCESSIBILITY_YES
                    : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
    }

    public static int yearMonthToPos(YearMonth ym) {
        int pos = (ym.getYear() - BASE_YEAR) * 12 + (ym.getMonthValue() - 1);
        return Math.max(0, Math.min(TOTAL_MONTHS - 1, pos));
    }

    public static YearMonth posToYearMonth(int pos) {
        int year = BASE_YEAR + (pos / 12);
        int month = (pos % 12) + 1;
        return YearMonth.of(year, month);
    }

    private class MonthAdapter extends Adapter<MonthVH> {
        @NonNull
        @Override
        public MonthVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            Context ctx = parent.getContext();
            int cardWidth = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight() - Ui.dp(ctx, 8);
            if (cardWidth <= 0) {
                cardWidth = ctx.getResources().getDisplayMetrics().widthPixels - Ui.dp(ctx, 36);
            }

            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(Ui.bordered(ctx, Ui.SURFACE, Ui.EDGE, 1, 17));
            card.setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 9), Ui.dp(ctx, 10), Ui.dp(ctx, 10));

            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                    cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
            int m4 = Ui.dp(ctx, 4);
            lp.leftMargin = m4;
            lp.rightMargin = m4;
            card.setLayoutParams(lp);
            return new MonthVH(card);
        }

        @Override
        public void onBindViewHolder(@NonNull MonthVH holder, int position) {
            holder.bind(posToYearMonth(position), position);
        }

        @Override
        public int getItemCount() {
            return TOTAL_MONTHS;
        }
    }

    private class MonthVH extends ViewHolder {
        final TextView titleTv;
        final View prevBtn;
        final View nextBtn;
        final LinearLayout[] cellBoxes = new LinearLayout[42];
        final TextView[] dayNums = new TextView[42];
        final TextView[] marks = new TextView[42];
        final TextView legendTv;

        MonthVH(LinearLayout card) {
            super(card);
            Context ctx = card.getContext();

            // Header row: "2026年12月" + < >
            LinearLayout header = new LinearLayout(ctx);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.bottomMargin = Ui.dp(ctx, 6);
            header.setLayoutParams(hlp);

            titleTv = Ui.text(ctx, "", 19, Ui.INK, Ui.TF_MEDIUM);
            titleTv.setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 4), Ui.dp(ctx, 4), Ui.dp(ctx, 4));
            titleTv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            header.addView(titleTv);

            prevBtn = arrowButton(ctx, R.drawable.ui_chevron_left, ctx.getString(R.string.month_prev));
            nextBtn = arrowButton(ctx, R.drawable.ui_chevron_right, ctx.getString(R.string.month_next));
            header.addView(prevBtn);
            header.addView(nextBtn);
            card.addView(header);

            // Weekday row: 一 二 三 四 五 六 日
            LinearLayout weekRow = new LinearLayout(ctx);
            weekRow.setOrientation(LinearLayout.HORIZONTAL);
            String wl = ctx.getString(R.string.week_labels);
            for (int c = 0; c < 7; c++) {
                TextView wt = Ui.text(ctx, String.valueOf(wl.charAt(c)), 12, Ui.MUTED, Ui.TF_REGULAR);
                wt.setGravity(Gravity.CENTER);
                wt.setPadding(0, Ui.dp(ctx, 2), 0, Ui.dp(ctx, 4));
                weekRow.addView(wt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            card.addView(weekRow);

            // 6 rows x 7 cols
            for (int r = 0; r < 6; r++) {
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                for (int c = 0; c < 7; c++) {
                    int idx = r * 7 + c;
                    LinearLayout cell = new LinearLayout(ctx);
                    cell.setOrientation(LinearLayout.VERTICAL);
                    cell.setGravity(Gravity.CENTER);
                    cell.setMinimumHeight(Ui.dp(ctx, 37));
                    cell.setPadding(Ui.dp(ctx, 1), Ui.dp(ctx, 4), Ui.dp(ctx, 1), Ui.dp(ctx, 3));

                    TextView num = Ui.text(ctx, "", 14, Ui.INK, Ui.TF_REGULAR);
                    num.setGravity(Gravity.CENTER);
                    cell.addView(num);

                    TextView mk = Ui.text(ctx, "", 8, Ui.GREEN, Ui.TF_REGULAR);
                    mk.setGravity(Gravity.CENTER);
                    LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    mlp.topMargin = Ui.dp(ctx, 2);
                    mk.setLayoutParams(mlp);
                    cell.addView(mk);

                    cellBoxes[idx] = cell;
                    dayNums[idx] = num;
                    marks[idx] = mk;
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    clp.setMargins(Ui.dp(ctx, 1), Ui.dp(ctx, 1), Ui.dp(ctx, 1), Ui.dp(ctx, 1));
                    row.addView(cell, clp);
                }
                card.addView(row);
            }

            // Legend row: "• 响铃     ◆ 跳过"
            legendTv = Ui.text(ctx,
                    "• " + ctx.getString(R.string.rings) + "     ◆ " + ctx.getString(R.string.skip),
                    11, Ui.MUTED, Ui.TF_REGULAR);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.topMargin = Ui.dp(ctx, 6);
            llp.leftMargin = Ui.dp(ctx, 4);
            legendTv.setLayoutParams(llp);
            card.addView(legendTv);
        }

        private View arrowButton(Context ctx, int iconRes, String desc) {
            android.widget.FrameLayout fl = new android.widget.FrameLayout(ctx);
            fl.setContentDescription(desc);
            fl.setClickable(true);
            fl.setFocusable(true);
            fl.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(ctx, 44), Ui.dp(ctx, 44)));
            ImageView iv = new ImageView(ctx);
            iv.setImageResource(iconRes);
            iv.setColorFilter(Ui.GREEN);
            fl.addView(iv, new android.widget.FrameLayout.LayoutParams(Ui.dp(ctx, 19), Ui.dp(ctx, 19), Gravity.CENTER));
            return fl;
        }

        void bind(YearMonth ym, int position) {
            Context ctx = itemView.getContext();
            titleTv.setText(Ui.formatYearMonth(ctx, ym.getYear(), ym.getMonthValue()));
            titleTv.setOnClickListener(v -> {
                if (listener != null) listener.onTitleClicked(ym);
            });
            prevBtn.setOnClickListener(v -> {
                if (position > 0) jumpToMonth(posToYearMonth(position - 1), true);
            });
            nextBtn.setOnClickListener(v -> {
                if (position + 1 < TOTAL_MONTHS) jumpToMonth(posToYearMonth(position + 1), true);
            });

            LocalDate firstOfMonth = ym.atDay(1);
            int offset = firstOfMonth.getDayOfWeek().getValue() - DayOfWeek.MONDAY.getValue();
            LocalDate gridStart = firstOfMonth.minusDays(offset);

            for (int i = 0; i < 42; i++) {
                LocalDate d = gridStart.plusDays(i);
                boolean inMonth = d.getMonthValue() == ym.getMonthValue() && d.getYear() == ym.getYear();
                boolean isToday = d.equals(today);

                int ringCount = 0;
                int skipCount = 0;
                if (scopedAlarms != null && appState != null) {
                    for (Alarm a : scopedAlarms) {
                        if (!a.enabled) continue;
                        DayEval eval = DateRules.evaluateDay(a, appState, d);
                        if (eval.ringsByRule) {
                            ringCount++;
                        } else {
                            DayEval.ReasonKind k = eval.primaryKind();
                            if (k == DayEval.ReasonKind.SKIP
                                    || ((k == DayEval.ReasonKind.HOLIDAY
                                         || k == DayEval.ReasonKind.LEAVE
                                         || k == DayEval.ReasonKind.SHARED)
                                        && DateRules.isScheduledBase(a, appState, d))) {
                                skipCount++;
                            }
                        }
                    }
                }
                boolean anyRing = ringCount > 0;
                boolean anySkip = skipCount > 0;

                LinearLayout cell = cellBoxes[i];
                TextView num = dayNums[i];
                TextView mk = marks[i];

                num.setText(String.valueOf(d.getDayOfMonth()));

                if (isToday) {
                    cell.setBackground(Ui.rounded(ctx, Ui.PINE, 9));
                    num.setTextColor(Ui.CREAM);
                    num.setTypeface(Ui.TF_MEDIUM);
                } else if (anySkip && inMonth) {
                    cell.setBackground(Ui.rounded(ctx, Ui.PEACH, 9));
                    num.setTextColor(Ui.INK);
                    num.setTypeface(Ui.TF_REGULAR);
                } else {
                    cell.setBackground(null);
                    num.setTextColor(inMonth ? Ui.INK : Color.parseColor("#8E9C92"));
                    num.setTypeface(Ui.TF_REGULAR);
                }

                if (anyRing && anySkip) {
                    mk.setText("• ◆");
                    mk.setTextColor(isToday ? Ui.GOLD : Ui.OCHRE);
                } else if (anyRing) {
                    mk.setText("•");
                    mk.setTextColor(isToday ? Ui.CREAM : Ui.GREEN);
                } else if (anySkip) {
                    mk.setText("◆");
                    mk.setTextColor(isToday ? Ui.GOLD : Ui.OCHRE);
                } else {
                    mk.setText(" ");
                }

                String desc = Ui.formatMonthDayWeekday(ctx, d)
                        + " · " + ctx.getString(R.string.calendar_counts, ringCount, skipCount);
                cell.setContentDescription(desc);
                cell.setClickable(true);
                cell.setOnClickListener(v -> {
                    if (listener != null && ym.equals(currentMonth)) {
                        listener.onDateClicked(d);
                    }
                });
            }
        }
    }
}
