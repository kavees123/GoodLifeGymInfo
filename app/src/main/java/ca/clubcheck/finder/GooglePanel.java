package ca.clubcheck.finder;

import static ca.clubcheck.finder.MainActivity.*;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.net.Uri;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.*;
import android.widget.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.json.JSONObject;

/**
 * Displays a bounded region of the original signed-out search page. Native code accepts a state or
 * a rectangle, never HTML or executable output. There is no JavaScript bridge to local app data.
 */
final class GooglePanel extends LinearLayout {
  final MainActivity a;
  final Directory.Club club;
  final FrameLayout viewport;
  final View cover;
  final LinearLayout notice, picture;
  final TextView message, imageNote, addImage, alternate;
  final ImageView image, manage, retry;
  final ProgressBar progress;
  WebView web;
  String script, problem, rectangle;
  boolean byAddress,
      disposed,
      showing,
      checking,
      paused,
      loading,
      inView,
      running,
      installed,
      measuring;
  int sequence, tries, version, epoch, misses;
  long displayedAt, ticket, remaining, started;
  final Rect visibleRect = new Rect();
  final Runnable follow = this::track, overdue = this::deadline, nextProbe = () -> probe(sequence);
  static final long MAX_AGE = 300_000L;
  static final String CHECK =
      "typeof window.__clubcheckQuery14==='function'?window.__clubcheckQuery14():'install'";
  static final String DURATION =
      "Only the visit length was visible. Try the other search for an hourly chart.";
  static final String NO_CHART = "The app couldn’t find the chart in this search result.";
  static final String LAYOUT = "The app found Popular times but couldn’t display the chart.";
  static final String SLOW = "The chart took too long to load.";
  static final String VERIFY = "Google requested verification. The chart is unavailable.";
  static final String ERROR = "Couldn’t load the Google chart. Try again later.";
  static final String OTHER = "Couldn’t match the chart to this club.";
  final Runnable expire =
      () -> {
        if (!disposed && showing)
          unavailable("This chart may be out of date. Tap refresh to check again.");
      };

  void deadline() {
    if (!disposed && running && loading) unavailable(tries == 0 ? SLOW : problem);
  }

  String preferred() {
    return "address-first-" + club.id;
  }

  static Uri url(Directory.Club c, boolean byAddress) {
    String name =
        "GoodLife Fitness "
            + c.title
            + (c.women && !c.title.toLowerCase(Locale.ROOT).contains("for women")
                ? " For Women"
                : "");
    return Uri.parse("https://www.google.com/search")
        .buildUpon()
        .appendQueryParameter("q", byAddress ? c.search() : name)
        .appendQueryParameter("hl", "en")
        .appendQueryParameter("gl", "ca")
        .build();
  }

  static Uri directions(Directory.Club c) {
    return Uri.parse("https://www.google.com/maps/dir/")
        .buildUpon()
        .appendQueryParameter("api", "1")
        .appendQueryParameter("destination", c.search())
        .build();
  }

  static boolean search(Uri uri) {
    return uri != null
        && "https".equals(uri.getScheme())
        && ("www.google.com".equals(uri.getHost()) || "www.google.ca".equals(uri.getHost()))
        && uri.getUserInfo() == null
        && (uri.getPort() == -1 || uri.getPort() == 443)
        && "/search".equals(uri.getPath());
  }

  static String desktopLayout(String browser) {
    if (browser == null || !browser.contains("Android")) return browser;
    return browser
            .replaceFirst("\\([^)]*Android[^)]*\\)", "(X11; Linux x86_64)")
            .replace(" Mobile ", " ")
        + " GoodLifeFinder/1.4 (WebView)";
  }

  void references() {
    boolean local = image.getDrawable() != null;
    manage.setVisibility(local ? VISIBLE : GONE);
    picture.setVisibility(!showing && local ? VISIBLE : GONE);
    addImage.setVisibility(!showing && !loading && !local ? VISIBLE : GONE);
    if (!loading && !showing && local) notice.setVisibility(GONE);
  }

  GooglePanel(MainActivity a, Directory.Club c) {
    super(a);
    this.a = a;
    club = c;
    byAddress = a.prefs.getBoolean(preferred(), false);
    setOrientation(VERTICAL);
    LinearLayout line = a.add(this, a.row());
    a.flex(line, a.text("Popular times", 16, WHITE, true));
    a.add(line, a.text("Google", 12, MIST, false), 2, 0, 3, 0);
    manage =
        a.add(
            line,
            a.icon(R.drawable.ic_bookmarkcheck, "Manage chart screenshot", BLUE, this::manage));
    manage.setVisibility(GONE);
    retry =
        a.add(line, a.icon(R.drawable.ic_refreshcw, "Refresh popular times", BLUE, this::refresh));
    viewport = new FrameLayout(a);
    viewport.setClipToOutline(true);
    viewport.setBackground(a.shape(0xff242b38, 13, 0));
    addView(viewport, a.lp(F, a.dp(64)));
    cover = new View(a);
    cover.setBackgroundColor(DARK);
    cover.setClickable(true);
    cover.setFocusable(false);
    viewport.addView(cover, new FrameLayout.LayoutParams(F, F));
    notice = a.add(this, a.row());
    a.pad(notice, 10, 10, 12, 10);
    notice.setBackground(a.shape(0xff262e3c, 12, 0));
    notice.setMinimumHeight(a.dp(57));
    progress = new ProgressBar(a, null, android.R.attr.progressBarStyleSmall);
    progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(BLUE));
    notice.addView(progress, a.lp(a.dp(18), a.dp(18)));
    message = a.flex(notice, a.text("", 13, MIST, false));
    a.pad(message, 8, 0, 2, 0);
    message.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
    alternate =
        a.add(
            this,
            a.button(
                "Try by address",
                R.drawable.ic_search,
                BLUE,
                0,
                () -> {
                  byAddress = !byAddress;
                  refresh();
                }));
    alternate.setTextSize(13);
    alternate.setVisibility(GONE);
    LinearLayout.LayoutParams other = a.lp(W, W);
    other.gravity = Gravity.CENTER_HORIZONTAL;
    alternate.setLayoutParams(other);
    addImage =
        a.add(
            this,
            a.button(
                "Use a chart screenshot",
                R.drawable.ic_bookmarkplus,
                BLUE,
                0,
                () -> a.pickChart(club)));
    addImage.setTextSize(13);
    addImage.setVisibility(GONE);
    LinearLayout.LayoutParams attach = a.lp(W, W);
    attach.gravity = Gravity.CENTER_HORIZONTAL;
    addImage.setLayoutParams(attach);
    picture = a.add(this, a.column());
    picture.setVisibility(GONE);
    imageNote = a.add(picture, a.text("", 12, 0xffffd29a, true), 1, 5, 1, 7);
    image = new ImageView(a);
    image.setAdjustViewBounds(true);
    image.setScaleType(ImageView.ScaleType.FIT_CENTER);
    image.setContentDescription("Saved chart for " + club.name() + ". Tap to manage.");
    a.action(image, this::manage);
    a.add(picture, image);
    viewport.addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or, ob) -> {
          if (!disposed && showing && web != null && r - l != or - ol && r > l) scheduleTrack(30);
        });
    addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or, ob) -> {
          if (!disposed) a.chartWork.request();
        });
    refresh();
  }

  private void setClip(boolean reveal) {
    if (web == null) return;
    viewport.setVisibility(VISIBLE);
    cover.setVisibility(reveal ? GONE : VISIBLE);
    viewport.setImportantForAccessibility(
        reveal
            ? IMPORTANT_FOR_ACCESSIBILITY_AUTO
            : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    web.setEnabled(reveal);
    web.setFocusable(reveal);
    if (!reveal && viewport.getLayoutParams().height != a.dp(2))
      viewport.setLayoutParams(a.lp(F, a.dp(2)));
  }

  void refresh() {
    if (disposed) return;
    ++sequence;
    drop();
    showing = false;
    checking = false;
    tries = misses = 0;
    problem = NO_CHART;
    displayedAt = 0;
    loading = true;
    ticket = ++a.chartWork.nextTicket;
    remaining = 22_000;
    installed = false;
    retry.setEnabled(false);
    retry.setAlpha(.42f);
    notice.setVisibility(VISIBLE);
    message.setText("Checking Google…");
    progress.setVisibility(INVISIBLE);
    alternate.setVisibility(GONE);
    alternate.setText(byAddress ? "Try by name" : "Try by address");
    addImage.setVisibility(GONE);
    if (image.getDrawable() == null) loadImage();
    a.chartWork.request();
  }

  boolean visibleInList() {
    if (disposed || paused || !isAttachedToWindow() || !isShown() || (!loading && !showing))
      return false;
    View target = showing ? viewport : notice;
    return target.getLocalVisibleRect(visibleRect)
        && visibleRect.height() >= a.dp(showing ? 8 : 12);
  }

  boolean before(GooglePanel other) {
    if (other == null) return true;
    boolean readable = visibleRect.height() * 3 >= notice.getHeight() * 2;
    boolean prior = other.visibleRect.height() * 3 >= other.notice.getHeight() * 2;
    return readable == prior ? ticket > other.ticket : readable;
  }

  void queueLabel(boolean queued) {
    String label = queued ? "Waiting for another chart…" : "Checking Google…";
    if (!label.contentEquals(message.getText())) message.setText(label);
  }

  void cacheFrame(boolean visible) {
    long pixels = (long) viewport.getWidth() * viewport.getHeight();
    boolean bounded =
        visible && showing && pixels > 0 && pixels <= 1_500_000 && viewport.isHardwareAccelerated();
    int style = bounded ? LAYER_TYPE_HARDWARE : LAYER_TYPE_NONE;
    if (viewport.getLayerType() != style) viewport.setLayerType(style, null);
  }

  // Keep the same page during a fling. A paused lookup spends no timeout budget.
  void park() {
    if (!running) return;
    running = false;
    ++epoch;
    measuring = false;
    removeCallbacks(nextProbe);
    removeCallbacks(overdue);
    removeCallbacks(follow);
    removeCallbacks(expire);
    if (loading) {
      remaining = Math.max(0, remaining - (SystemClock.uptimeMillis() - started));
      progress.setVisibility(INVISIBLE);
    }
    if (web != null) web.onPause();
  }

  void wake() {
    if (disposed || paused || running || a.chartWork.moving || (!showing && !loading)) return;
    running = true;
    ++epoch;
    if (web != null) web.onResume();
    if (showing) {
      long left = MAX_AGE - (SystemClock.elapsedRealtime() - displayedAt);
      if (left <= 0) {
        expire.run();
        return;
      }
      postDelayed(expire, left);
      scheduleTrack(140);
      return;
    }
    started = SystemClock.uptimeMillis();
    if (remaining <= 0) {
      deadline();
      return;
    }
    progress.setVisibility(VISIBLE);
    postDelayed(overdue, remaining);
    if (web != null) {
      if (checking) scheduleProbe(110);
      return;
    }
    try {
      if (a.focusScript == null) {
        unavailable(ERROR);
        return;
      }
      JSONObject info =
          new JSONObject()
              .put("title", club.title)
              .put("street", club.street)
              .put("postal", club.postal)
              .put("city", club.city);
      script =
          "(()=>{const focus="
              + a.focusScript
              + ";const club="
              + info
              + ";window.__clubcheckQuery14=()=>focus(club);return"
              + " window.__clubcheckQuery14();})()";
      setup(sequence);
      web.loadUrl(url(club, byAddress).toString());
    } catch (Exception | LinkageError bad) {
      unavailable(ERROR);
    }
  }

  void scheduleProbe(long delay) {
    removeCallbacks(nextProbe);
    if (running && loading && web != null) postDelayed(nextProbe, delay);
  }

  void evaluate(WebView page, ValueCallback<String> receive) {
    int run = epoch;
    if (!running || page == null || page != web || disposed) return;
    page.evaluateJavascript(
        installed ? CHECK : script,
        out -> {
          if (!running || run != epoch || page != web || disposed) return;
          installed = out != null && !"null".equals(out) && !"install".equals(value(out));
          receive.onReceiveValue(out);
        });
  }

  @SuppressLint("SetJavaScriptEnabled")
  void setup(final int token) {
    WebView page = new WebView(a);
    web = page;
    page.setContentDescription("Google Popular times for " + club.name());
    page.setBackgroundColor(0xff202124);
    page.setSaveEnabled(false);
    page.setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
    page.setVerticalScrollBarEnabled(false);
    page.setHorizontalScrollBarEnabled(false);
    page.setOverScrollMode(OVER_SCROLL_NEVER);
    WebSettings settings = page.getSettings();
    settings.setJavaScriptEnabled(true);
    settings.setDomStorageEnabled(true);
    settings.setGeolocationEnabled(false);
    settings.setAllowContentAccess(false);
    settings.setAllowFileAccess(false);
    settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
    settings.setJavaScriptCanOpenWindowsAutomatically(false);
    settings.setSupportMultipleWindows(false);
    settings.setUseWideViewPort(true);
    settings.setLoadWithOverviewMode(false);
    settings.setSupportZoom(false);
    settings.setUserAgentString(desktopLayout(settings.getUserAgentString()));
    page.setPivotX(0f);
    page.setPivotY(0f);
    settings.setCacheMode(WebSettings.LOAD_DEFAULT);
    CookieManager.getInstance().setAcceptThirdPartyCookies(page, false);
    page.setWebChromeClient(
        new WebChromeClient() {
          @Override
          public void onPermissionRequest(PermissionRequest r) {
            r.deny();
          }

          @Override
          public boolean onCreateWindow(
              WebView w, boolean dialog, boolean gesture, android.os.Message msg) {
            return false;
          }

          @Override
          public void onGeolocationPermissionsShowPrompt(
              String host, GeolocationPermissions.Callback cb) {
            cb.invoke(host, false, false);
          }

          @Override
          public boolean onShowFileChooser(
              WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
            cb.onReceiveValue(null);
            return true;
          }

          @Override
          public boolean onJsAlert(WebView v, String u, String message, JsResult r) {
            r.cancel();
            return true;
          }

          @Override
          public boolean onJsConfirm(WebView v, String u, String message, JsResult r) {
            r.cancel();
            return true;
          }

          @Override
          public boolean onJsPrompt(
              WebView v, String u, String message, String d, JsPromptResult r) {
            r.cancel();
            return true;
          }
        });
    page.setWebViewClient(
        new WebViewClient() {
          boolean current() {
            return !disposed && token == sequence && web == page;
          }

          void reject(String why) {
            if (!current()) return;
            cover.setVisibility(VISIBLE);
            a.ui.post(
                () ->
                    a.chartWork.afterScroll(
                        () -> {
                          if (current()) unavailable(why);
                        }));
          }

          @Override
          public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
            if (!req.isForMainFrame()) return false;
            if (!current() || showing || req.hasGesture()) return true;
            if (search(req.getUrl())) return false;
            reject(VERIFY);
            return true;
          }

          @Override
          public void onPageStarted(WebView v, String url, Bitmap icon) {
            if (!current()) return;
            installed = false;
            if (showing || url == null || !search(Uri.parse(url))) reject(VERIFY);
          }

          @Override
          public void onPageCommitVisible(WebView v, String url) {
            start(url);
          }

          @Override
          public void onPageFinished(WebView v, String url) {
            start(url);
          }

          void start(String url) {
            if (!current() || showing || checking) return;
            if (url == null || !search(Uri.parse(url))) {
              reject(VERIFY);
              return;
            }
            checking = true;
            scheduleProbe(240);
          }

          @Override
          public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
            if (r.isForMainFrame()) reject(ERROR);
          }

          @Override
          public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse e) {
            if (r.isForMainFrame())
              reject(e.getStatusCode() == 429 || e.getStatusCode() == 403 ? VERIFY : ERROR);
          }

          @Override
          public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
            if (current()) {
              web = null;
              viewport.removeView(v);
              v.destroy();
              unavailable(ERROR);
            }
            return true;
          }
        });
    page.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, true);
    // Preserve day selection and horizontal swipes. Vertical drags scroll the parent list.
    page.setOnTouchListener(
        new View.OnTouchListener() {
          float y, x;
          boolean diverted;

          @Override
          public boolean onTouch(View v, MotionEvent event) {
            int type = event.getActionMasked();
            if (type == MotionEvent.ACTION_DOWN) {
              y = event.getRawY();
              x = event.getRawX();
              diverted = false;
            }
            if (type == MotionEvent.ACTION_MOVE) {
              float dy = Math.abs(event.getRawY() - y);
              if (!diverted && dy > a.dp(6) && dy > Math.abs(event.getRawX() - x)) {
                diverted = true;
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                page.onTouchEvent(cancel);
                cancel.recycle();
                if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(false);
              }
            }
            if (type == MotionEvent.ACTION_UP && showing) scheduleTrack(110);
            return diverted;
          }
        });
    page.setOnScrollChangeListener(
        (v, x, y, ox, oy) -> {
          if (showing
              && !disposed
              && page == web
              && (Math.abs(y - oy) > 2 || Math.abs(x - ox) > 2)) {
            cover.setVisibility(VISIBLE);
            scheduleTrack(80);
          }
        });
    viewport.addView(
        page, 0, new FrameLayout.LayoutParams(a.dp(1280), a.dp(900), Gravity.LEFT | Gravity.TOP));
    setClip(false);
  }

  String value(String raw) {
    return raw == null ? "" : raw.replace("\"", "");
  }

  boolean current(WebView page, int token) {
    return !disposed && page != null && web == page && token == sequence;
  }

  void reason(String status) {
    if ("duration".equals(status)) problem = DURATION;
    else if ("other".equals(status) || "ambiguous".equals(status)) problem = OTHER;
    else if ("gone".equals(status)
        || "layout".equals(status)
        || "null".equals(status)
        || status.isEmpty()) problem = LAYOUT;
  }

  void again(int token, String status) {
    if (!current(web, token) || showing || !running) return;
    if ("restricted".equals(status)) {
      unavailable(VERIFY);
      return;
    }
    reason(status);
    if (++tries >= 19) {
      unavailable(problem);
      return;
    }
    long wait = "moving".equals(status) ? 130 : tries <= 4 ? 320 : tries <= 10 ? 590 : 880;
    scheduleProbe(wait);
  }

  void probe(int token) {
    WebView page = web;
    int run = epoch;
    if (!current(page, token) || showing || !running || !checking) return;
    evaluate(
        page,
        out -> {
          if (!current(page, token) || showing) return;
          String key = value(out);
          if (sizes(key) == null) {
            again(token, key);
            return;
          }
          // Ads or other late layout changes can move the chart during the first paint.
          page.postVisualStateCallback(
              token,
              new WebView.VisualStateCallback() {
                @Override
                public void onComplete(long id) {
                  if (!current(page, token) || showing || run != epoch || !running) return;
                  postDelayed(
                      () -> {
                        if (!current(page, token) || showing || run != epoch || !running) return;
                        evaluate(
                            page,
                            raw -> {
                              if (!current(page, token) || showing) return;
                              String checked = value(raw);
                              if (!checked.equals(key) && tries < 9 && sizes(checked) != null) {
                                again(token, "moving");
                                return;
                              }
                              if (!fit(checked)) {
                                again(token, checked);
                                return;
                              }
                              showChart();
                            });
                      },
                      160);
                }
              });
        });
  }

  // CSS height, width, browser width, left, top, browser height.
  static int[] sizes(String key) {
    if (key == null || key.length() > 80) return null;
    String[] p = key.split(":", -1);
    if (p.length != 7 || !"chart".equals(p[0])) return null;
    try {
      int h = Integer.parseInt(p[1]), w = Integer.parseInt(p[2]), window = Integer.parseInt(p[3]);
      int x = Integer.parseInt(p[4]), y = Integer.parseInt(p[5]), viewH = Integer.parseInt(p[6]);
      if (window < 160
          || window > 4096
          || viewH < 100
          || viewH > 4096
          || w < 135
          || w > window
          || h < 73
          || h > 760
          || x < 0
          || y < 0
          || x > window - w
          || y > viewH - h) return null;
      return new int[] {h, w, window, x, y, viewH};
    } catch (NumberFormatException ignored) {
      return null;
    }
  }

  static int displayHeight(String key, int width, int limit) {
    int[] m = sizes(key);
    if (m == null || width < 1) return 0;
    int pixels = (int) Math.ceil((double) width * m[0] / m[1]);
    return pixels > 0 && pixels <= limit ? pixels : 0;
  }

  static float pageScale(String key, int width, int pageWidth) {
    int[] m = sizes(key);
    if (m == null || width <= 0 || pageWidth <= 0) return 0;
    return ((float) width / pageWidth) * m[2] / m[1];
  }

  boolean fit(String key) {
    int[] m = sizes(key);
    if (m == null || web == null) return false;
    int room = viewport.getWidth() > 0 ? viewport.getWidth() : viewport.getMeasuredWidth();
    int height = displayHeight(key, room, a.dp(780));
    int browserWidth = web.getWidth() > 0 ? web.getWidth() : web.getMeasuredWidth();
    float scale = pageScale(key, room, browserWidth);
    if (height <= 0 || scale <= 0 || scale > 4) return false;
    if (key.equals(rectangle)
        && viewport.getLayoutParams().height == height
        && web.getScaleX() == scale) return true;
    float ratio = (float) room / m[1];
    web.setScaleX(scale);
    web.setScaleY(scale);
    web.setTranslationX(-m[3] * ratio);
    web.setTranslationY(-m[4] * ratio);
    if (viewport.getLayoutParams().height != height) viewport.setLayoutParams(a.lp(F, height));
    rectangle = key;
    return true;
  }

  void scheduleTrack(long delay) {
    removeCallbacks(follow);
    if (running && showing && !paused && !disposed && web != null) postDelayed(follow, delay);
  }

  void track() {
    WebView page = web;
    int id = sequence;
    if (!running || !current(page, id) || !showing || paused || measuring) return;
    if (!visibleInList()) {
      park();
      a.chartWork.request();
      return;
    }
    measuring = true;
    evaluate(
        page,
        raw -> {
          if (!current(page, id)) return;
          measuring = false;
          if (!showing || paused) return;
          String key = value(raw);
          if ("restricted".equals(key)) {
            unavailable(VERIFY);
            return;
          }
          if (fit(key)) {
            misses = 0;
            cover.setVisibility(GONE);
            scheduleTrack(SystemClock.elapsedRealtime() - displayedAt < 3500 ? 780 : 4200);
          } else {
            cover.setVisibility(VISIBLE);
            reason(key);
            if (++misses >= 7) {
              unavailable(problem);
              return;
            }
            scheduleTrack(350);
          }
        });
  }

  void showChart() {
    loading = false;
    showing = true;
    displayedAt = SystemClock.elapsedRealtime();
    removeCallbacks(nextProbe);
    removeCallbacks(overdue);
    removeCallbacks(expire);
    postDelayed(expire, MAX_AGE);
    if (rectangle != null) a.prefs.edit().putBoolean(preferred(), byAddress).apply();
    misses = 0;
    scheduleTrack(350);
    progress.setVisibility(INVISIBLE);
    notice.setVisibility(GONE);
    addImage.setVisibility(GONE);
    picture.setVisibility(GONE);
    retry.setEnabled(true);
    retry.setAlpha(1f);
    alternate.setVisibility(GONE);
    references();
    setClip(true);
    a.chartWork.request();
  }

  void unavailable(String why) {
    if (disposed) return;
    ++sequence;
    drop();
    loading = false;
    showing = false;
    checking = false;
    notice.setVisibility(VISIBLE);
    progress.setVisibility(GONE);
    retry.setEnabled(true);
    retry.setAlpha(1f);
    message.setText(why);
    references();
    boolean canTry =
        NO_CHART.equals(why) || OTHER.equals(why) || LAYOUT.equals(why) || DURATION.equals(why);
    alternate.setVisibility(canTry && image.getDrawable() == null ? VISIBLE : GONE);
    if (image.getDrawable() != null && canTry) byAddress = !byAddress;
    a.chartWork.request();
  }

  void loadImage() {
    int id = ++version;
    a.io.execute(
        () -> {
          if (!ChartPhoto.exists(a, club)) return;
          Bitmap bitmap = ChartPhoto.get(a, club);
          long time = ChartPhoto.savedAt(a, club);
          a.ui.post(
              () ->
                  a.chartWork.afterScroll(
                      () -> {
                        if (disposed || id != version || bitmap == null) return;
                        renderImage(bitmap, time);
                      }));
        });
  }

  void renderImage(Bitmap bitmap, long stamp) {
    manage.setVisibility(VISIBLE);
    addImage.setVisibility(GONE);
    String date =
        Instant.ofEpochMilli(stamp)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.CANADA));
    imageNote.setText("Screenshot saved " + date + "  ·  Not live");
    image.setImageBitmap(bitmap);
    picture.setVisibility(showing ? GONE : VISIBLE);
    alternate.setVisibility(GONE);
    references();
  }

  void manage() {
    if (disposed) return;
    new AlertDialog.Builder(a)
        .setTitle("Saved chart for " + club.name())
        .setItems(
            new String[] {"Replace screenshot", "Remove screenshot"},
            (d, n) -> {
              if (n == 0) {
                a.pickChart(club);
                return;
              }
              new AlertDialog.Builder(a)
                  .setTitle("Remove this saved chart?")
                  .setMessage("This keeps the original screenshot on your phone.")
                  .setNegativeButton("Cancel", null)
                  .setPositiveButton(
                      "Remove",
                      (z, i) -> {
                        ++version;
                        ChartPhoto.delete(a, club);
                        image.setImageDrawable(null);
                        picture.setVisibility(GONE);
                        manage.setVisibility(GONE);
                        if (!showing && !loading) notice.setVisibility(VISIBLE);
                        references();
                      })
                  .show();
            })
        .setNegativeButton("Cancel", null)
        .show();
  }

  void drop() {
    ++epoch;
    running = false;
    loading = false;
    script = null;
    removeCallbacks(nextProbe);
    cacheFrame(false);
    removeCallbacks(expire);
    removeCallbacks(overdue);
    removeCallbacks(follow);
    measuring = false;
    rectangle = null;
    viewport.setVisibility(GONE);
    WebView v = web;
    web = null;
    if (v != null) {
      viewport.removeView(v);
      v.setOnScrollChangeListener(null);
      v.setOnTouchListener(null);
      v.stopLoading();
      v.setWebViewClient(new WebViewClient());
      v.setWebChromeClient(null);
      v.destroy();
    }
  }

  void pause() {
    if (paused) return;
    paused = true;
    park();
    cacheFrame(false);
  }

  void resume() {
    paused = false;
    if (showing && SystemClock.elapsedRealtime() - displayedAt >= MAX_AGE) expire.run();
    else a.chartWork.request();
  }

  void destroyPanel() {
    disposed = true;
    ++sequence;
    ++version;
    drop();
    image.setImageDrawable(null);
  }
}
