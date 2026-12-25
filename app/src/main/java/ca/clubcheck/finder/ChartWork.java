package ca.clubcheck.finder;

import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.ScrollView;
import java.util.ArrayDeque;

/** Schedule lookups after a drag or fling has settled, retaining each open page. */
final class ChartWork {
  static final long SETTLE_MS = 140;
  final MainActivity a;
  final ArrayDeque<Runnable> pending = new ArrayDeque<>();
  boolean moving, finger, scheduled, resumed, requested;
  long lastMove, nextTicket;
  final Runnable check = this::settle;
  final Runnable dispatch = this::reconcile;

  ChartWork(MainActivity activity) {
    a = activity;
  }

  final class ClubList extends ScrollView {
    final int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
    float downX, downY;
    boolean vertical;

    ClubList() {
      super(a);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
      if (this != a.scrolling) return super.dispatchTouchEvent(event);
      int action = event.getActionMasked();
      if (action == MotionEvent.ACTION_DOWN) {
        finger = true;
        vertical = false;
        downX = event.getX();
        downY = event.getY();
      } else if (action == MotionEvent.ACTION_MOVE) {
        float dy = Math.abs(event.getY() - downY);
        if (!vertical && dy > slop && dy > Math.abs(event.getX() - downX)) {
          vertical = true;
          requestDisallowInterceptTouchEvent(false);
          motion();
        }
      }
      try {
        return super.dispatchTouchEvent(event);
      } finally {
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
          finger = false;
          if (moving) arm();
        }
      }
    }

    @Override
    protected void onScrollChanged(int x, int y, int oldX, int oldY) {
      super.onScrollChanged(x, y, oldX, oldY);
      if (this == a.scrolling && y != oldY) motion();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
      super.onSizeChanged(w, h, oldW, oldH);
      if (this == a.scrolling) request();
    }
  }

  void motion() {
    lastMove = SystemClock.uptimeMillis();
    if (moving) return;
    moving = true;
    a.ui.removeCallbacks(dispatch);
    requested = false;
    for (GooglePanel panel : a.panels.values()) panel.park();
    arm();
  }

  void arm() {
    if (scheduled || finger) return;
    scheduled = true;
    a.ui.postDelayed(check, SETTLE_MS);
  }

  void settle() {
    scheduled = false;
    if (!moving || finger) return;
    long remaining = SETTLE_MS - (SystemClock.uptimeMillis() - lastMove);
    if (remaining > 0) {
      scheduled = true;
      a.ui.postDelayed(check, remaining);
      return;
    }
    moving = false;
    drain();
    request();
  }

  void afterScroll(Runnable change) {
    if (a.isDestroyed()) return;
    if (moving) pending.addLast(change);
    else change.run();
  }

  void drain() {
    while (!moving && !pending.isEmpty() && !a.isDestroyed()) pending.removeFirst().run();
  }

  void reset() {
    a.ui.removeCallbacks(dispatch);
    requested = false;
    a.ui.removeCallbacks(check);
    moving = finger = scheduled = false;
    if (!pending.isEmpty()) a.ui.post(this::drain);
  }

  void request() {
    if (!resumed || moving || a.page != MainActivity.Page.NEARBY || a.isDestroyed()) return;
    if (!requested) {
      requested = true;
      a.ui.postDelayed(dispatch, 32);
    }
  }

  void reconcile() {
    requested = false;
    if (!resumed || moving || a.page != MainActivity.Page.NEARBY || a.isDestroyed()) return;
    GooglePanel priority = null;
    for (GooglePanel p : a.panels.values()) {
      p.inView = p.visibleInList();
      p.cacheFrame(p.inView);
      if (p.inView && p.loading && p.before(priority)) priority = p;
    }
    // Pause the previous lookup before handing the slot to a new card.
    for (GooglePanel p : a.panels.values()) {
      if (!p.inView || (p.loading && p != priority)) p.park();
      if (p.inView && p.loading) p.queueLabel(p != priority);
    }
    for (GooglePanel p : a.panels.values()) {
      if (p.inView && (p.showing || p == priority)) p.wake();
    }
  }
}
