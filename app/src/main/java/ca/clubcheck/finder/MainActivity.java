package ca.clubcheck.finder;

import static ca.clubcheck.finder.Directory.*;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.*;
import android.location.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.util.TypedValue;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import ca.clubcheck.finder.Locations.Spot;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Single-activity club browser. Saved places and the hours cache use separate stores. */
public final class MainActivity extends Activity {
  static final int F = -1, W = -2;
  static final int RED = 0xffe42b43,
      DARK = 0xff1c212c,
      WHITE = 0xffffffff,
      MIST = 0xffc5ccda,
      BLUE = 0xffa7ccff;
  int bg, card, ink, muted, rule, brand, link, soft, green, alert;
  boolean night, foreground, initialized, refreshing;
  LinearLayout root, main, header;
  ScrollView scrolling;
  final Handler ui = new Handler(Looper.getMainLooper());
  final ExecutorService io = Executors.newFixedThreadPool(3);
  final Map<Integer, Club> clubs = new LinkedHashMap<>();
  final Set<Integer> liveIds = new HashSet<>(), loadingHours = new HashSet<>();
  final Map<Integer, TextView> statuses = new HashMap<>(), detailSources = new HashMap<>();
  final Map<Integer, Long> stamps = new HashMap<>();
  final Set<Integer> expanded = new LinkedHashSet<>();
  final Map<Integer, GooglePanel> panels = new LinkedHashMap<>();
  final ChartWork chartWork = new ChartWork(this);
  String focusScript;
  int range = 10, generation, lookup;
  long lastFetch;
  boolean failed;
  TextView summary;
  SharedPreferences prefs, cache;
  Locations saved;
  Spot current;
  int pictureClub = -1;
  Uri pendingPicture;
  boolean initializedPicture;
  static final int CHOOSE_CHART = 302, REQUEST_LOCATION = 18;

  enum Page {
    NEARBY,
    SEARCH,
    SAVED,
    EDIT,
    HOURS,
    ABOUT
  }

  Page page = Page.NEARBY, prior = Page.NEARBY, editFrom = Page.NEARBY;
  int listY, hourId;
  EditText query;
  TextView searchNote;
  LinearLayout suggestions;
  LocationListener listener;
  LocationManager manager;
  Spot draft, editing;
  String draftLabel;
  Boolean draftDefault;

  void pickChart(Club club) {
    pictureClub = club.id;
    Intent intent =
        new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*");
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    try {
      startActivityForResult(intent, CHOOSE_CHART);
    } catch (ActivityNotFoundException e) {
      pictureClub = -1;
      say("No image picker available.");
    }
  }

  @Override
  protected void onActivityResult(int req, int result, Intent data) {
    super.onActivityResult(req, result, data);
    if (req != CHOOSE_CHART) return;
    Uri uri = result == RESULT_OK && data != null ? data.getData() : null;
    if (uri == null || !"content".equals(uri.getScheme())) {
      pictureClub = -1;
      return;
    }
    pendingPicture = uri;
    showPickedChart();
  }

  void showPickedChart() {
    if (!initialized || pendingPicture == null || initializedPicture) return;
    Club c = clubs.get(pictureClub);
    if (c == null || !panels.containsKey(c.id)) {
      finishPicture();
      return;
    }
    initializedPicture = true;
    ChartPhoto.preview(this, c, pendingPicture);
  }

  void finishPicture() {
    pendingPicture = null;
    pictureClub = -1;
    initializedPicture = false;
  }

  final Runnable minute =
      new Runnable() {
        public void run() {
          if (foreground) {
            chartWork.afterScroll(MainActivity.this::updateClocks);
            ui.postDelayed(this, 60000 - (System.currentTimeMillis() % 60000) + 200);
          }
        }
      };

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    night =
        (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
    bg = col(0xf1f3f7, 0x101114);
    card = col(0xffffff, 0x1c1e23);
    ink = col(0x181b23, 0xf5f6fa);
    muted = col(0x57606f, 0xb7bdc8);
    rule = col(0xdfe3eb, 0x34363f);
    brand = col(0xca1634, 0xff8795);
    link = col(0x235aa8, 0xa6c9ff);
    soft = col(0xe5ecf9, 0x28344c);
    green = col(0x13704c, 0x70e0b4);
    alert = col(0xa03449, 0xff91a1);
    prefs = getSharedPreferences("preferences", MODE_PRIVATE);
    cache = getSharedPreferences("club_hours", MODE_PRIVATE);
    saved = new Locations(getSharedPreferences("locations", MODE_PRIVATE));
    manager = (LocationManager) getSystemService(LOCATION_SERVICE);
    range = prefs.getInt("radius", 10);
    current = saved.find(saved.home);
    if (state != null)
      try {
        String point = state.getString("point", "");
        current = point.isEmpty() ? null : new Spot(new JSONObject(point));
        pictureClub = state.getInt("pictureClub", -1);
        String picked = state.getString("picked", "");
        if (!picked.isEmpty()) pendingPicture = Uri.parse(picked);
        int[] opened = state.getIntArray("opened");
        if (opened != null) for (int id : opened) expanded.add(id);
        listY = state.getInt("y", 0);
      } catch (JSONException ignored) {
      }
    root = column();
    root.setBackgroundColor(bg);
    setContentView(root);
    Window w = getWindow();
    if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
    int flags =
        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
    if (!night)
      flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
    w.getDecorView().setSystemUiVisibility(flags);
    root.setOnApplyWindowInsetsListener(
        (v, ins) -> {
          if (Build.VERSION.SDK_INT >= 30) {
            Insets b =
                ins.getInsets(
                    WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout()
                        | WindowInsets.Type.ime());
            root.setPadding(b.left, b.top, b.right, b.bottom);
          } else
            root.setPadding(
                ins.getSystemWindowInsetLeft(),
                ins.getSystemWindowInsetTop(),
                ins.getSystemWindowInsetRight(),
                ins.getSystemWindowInsetBottom());
          return ins;
        });
    if (Build.VERSION.SDK_INT >= 33)
      getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0, this::back);
    main = column();
    root.addView(main, lp(F, W));
    add(main, text("Loading club directory…", 16, muted, false), 32, 50, 32, 0);
    io.execute(this::loadDirectory);
  }

  void loadDirectory() {
    List<Club> data = new ArrayList<>();
    try {
      focusScript = Directory.read(getAssets().open("chart-focus.js"), 45000).trim();
    } catch (Exception ignored) {
    }
    try {
      data = decode(new JSONArray(Directory.read(getAssets().open("directory.json"), 3_000_000)));
    } catch (Exception ignored) {
    }
    Map<Integer, Club> rows = new LinkedHashMap<>();
    Map<Integer, Long> updated = new HashMap<>();
    for (Club c : data) rows.put(c.id, c);
    for (Object value : cache.getAll().values())
      try {
        JSONObject json = new JSONObject((String) value);
        Club c = new Club(json);
        rows.put(c.id, c);
        updated.put(c.id, json.getLong("synced"));
      } catch (Exception ignored) {
      }
    ui.post(
        () -> {
          if (isDestroyed()) return;
          clubs.putAll(rows);
          stamps.putAll(updated);
          initialized = true;
          home(listY);
          showPickedChart();
          if (current != null) refresh();
        });
  }

  @Override
  protected void onStart() {
    super.onStart();
    foreground = true;
    if (initialized && current != null && page == Page.NEARBY) refresh();
    ui.removeCallbacks(minute);
    ui.post(minute);
  }

  @Override
  protected void onStop() {
    foreground = false;
    stopGPS();
    ui.removeCallbacks(minute);
    super.onStop();
  }

  @Override
  protected void onPause() {
    chartWork.resumed = false;
    chartWork.reset();
    for (GooglePanel p : panels.values()) p.pause();
    super.onPause();
  }

  @Override
  protected void onResume() {
    super.onResume();
    chartWork.resumed = true;
    if (page == Page.NEARBY) for (GooglePanel p : panels.values()) p.resume();
    chartWork.request();
  }

  @Override
  public void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    if (current != null)
      try {
        b.putString("point", current.data().toString());
      } catch (JSONException ignored) {
      }
    b.putInt("pictureClub", pictureClub);
    if (pendingPicture != null) b.putString("picked", pendingPicture.toString());
    int[] opened = new int[expanded.size()];
    int i = 0;
    for (int id : expanded) opened[i++] = id;
    b.putIntArray("opened", opened);
    b.putInt("y", page == Page.NEARBY && scrolling != null ? scrolling.getScrollY() : listY);
  }

  @Override
  public void onDestroy() {
    generation++;
    lookup++;
    chartWork.resumed = false;
    chartWork.pending.clear();
    clearCards();
    stopGPS();
    ui.removeCallbacksAndMessages(null);
    io.shutdownNow();
    super.onDestroy();
  }

  @Override
  public void onBackPressed() {
    back();
  }

  void back() {
    switch (page) {
      case SAVED:
      case HOURS:
      case ABOUT:
        home(listY);
        break;
      case SEARCH:
        if (prior == Page.EDIT && draft == null) {
          draftLabel = null;
          draftDefault = null;
          bookmarks();
        } else if (prior == Page.EDIT) editor();
        else if (prior == Page.SAVED) bookmarks();
        else home(listY);
        break;
      case EDIT:
        if (editFrom == Page.SAVED) bookmarks();
        else home(listY);
        break;
      default:
        finish();
    }
  }

  int col(int light, int dark) {
    return 0xff000000 | (night ? dark : light);
  }

  int dp(int x) {
    return Math.round(getResources().getDisplayMetrics().density * x);
  }

  LinearLayout column() {
    LinearLayout v = new LinearLayout(this);
    v.setOrientation(LinearLayout.VERTICAL);
    return v;
  }

  LinearLayout row() {
    LinearLayout v = new LinearLayout(this);
    v.setOrientation(LinearLayout.HORIZONTAL);
    v.setGravity(Gravity.CENTER_VERTICAL);
    return v;
  }

  LinearLayout.LayoutParams lp(int w, int h) {
    return new LinearLayout.LayoutParams(w, h);
  }

  void pad(View v, int l, int t, int r, int b) {
    v.setPadding(dp(l), dp(t), dp(r), dp(b));
  }

  <V extends View> V add(LinearLayout parent, V child, int l, int t, int r, int b) {
    LinearLayout.LayoutParams params =
        lp(parent.getOrientation() == LinearLayout.VERTICAL ? F : W, W);
    params.setMargins(dp(l), dp(t), dp(r), dp(b));
    parent.addView(child, params);
    return child;
  }

  <V extends View> V add(LinearLayout parent, V child) {
    return add(parent, child, 0, 0, 0, 0);
  }

  <V extends View> V flex(LinearLayout parent, V child) {
    LinearLayout.LayoutParams p = lp(0, W);
    p.weight = 1;
    parent.addView(child, p);
    return child;
  }

  GradientDrawable shape(int color, int radius, int outline) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radius));
    if (outline != 0) d.setStroke(Math.max(1, dp(1)), outline);
    return d;
  }

  TextView text(String s, float size, int color, boolean bold) {
    TextView v = new TextView(this);
    v.setText(s);
    v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
    v.setTextColor(color);
    v.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
    v.setIncludeFontPadding(false);
    v.setGravity(Gravity.CENTER_VERTICAL);
    return v;
  }

  Drawable draw(int id, int size, int color) {
    Drawable d = getDrawable(id).mutate();
    d.setTint(color);
    d.setBounds(0, 0, dp(size), dp(size));
    return d;
  }

  ImageView image(int id, int size, int color) {
    ImageView i = new ImageView(this);
    i.setImageDrawable(draw(id, size, color));
    i.setScaleType(ImageView.ScaleType.FIT_CENTER);
    i.setAdjustViewBounds(true);
    i.setMaxWidth(dp(size));
    i.setMaxHeight(dp(size));
    return i;
  }

  void action(View v, Runnable r) {
    v.setFocusable(true);
    v.setOnClickListener(x -> r.run());
    TypedValue value = new TypedValue();
    getTheme().resolveAttribute(android.R.attr.selectableItemBackground, value, true);
    if (value.resourceId != 0) v.setForeground(getDrawable(value.resourceId));
  }

  ImageView icon(int id, String hint, int color, Runnable r) {
    ImageView v = image(id, 44, color);
    pad(v, 12, 12, 12, 12);
    v.setMinimumWidth(dp(44));
    v.setMinimumHeight(dp(44));
    v.setContentDescription(hint);
    v.setTooltipText(hint);
    action(v, r);
    return v;
  }

  TextView button(String s, int id, int color, int surface, Runnable r) {
    TextView v = text(s, 14, color, true);
    v.setGravity(Gravity.CENTER);
    v.setMinHeight(dp(45));
    pad(v, 11, 9, 11, 9);
    if (id != 0) {
      v.setCompoundDrawables(draw(id, 18, color), null, null, null);
      v.setCompoundDrawablePadding(dp(6));
    }
    if (surface != 0) v.setBackground(shape(surface, 14, 0));
    action(v, r);
    return v;
  }

  TextView primary(String s, int id, Runnable r) {
    TextView v = button(s, id, WHITE, 0xffd5203b, r);
    v.setMinHeight(dp(50));
    return v;
  }

  void line(LinearLayout box, int color, int top, int bottom) {
    View v = new View(this);
    v.setBackgroundColor(color);
    LinearLayout.LayoutParams p = lp(F, 1);
    p.setMargins(0, dp(top), 0, dp(bottom));
    box.addView(v, p);
  }

  LinearLayout box() {
    LinearLayout b = column();
    b.setBackground(shape(card, 19, rule));
    return b;
  }

  void note(String s) {
    add(main, text(s, 13, muted, false), 4, 12, 4, 6);
  }

  void section(String s) {
    add(main, text(s, 16, ink, true), 3, 21, 3, 10);
  }

  void say(String s) {
    Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
  }

  void hideKeys() {
    ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
        .hideSoftInputFromWindow(root.getWindowToken(), 0);
  }

  void closeCard(int id) {
    expanded.remove(id);
    detailSources.remove(id);
    GooglePanel panel = panels.remove(id);
    if (panel != null) panel.destroyPanel();
    chartWork.request();
  }

  void clearCards() {
    for (int id : new ArrayList<>(panels.keySet())) closeCard(id);
    expanded.clear();
    detailSources.clear();
  }

  void retainCards(List<Club> nearby) {
    Set<Integer> visible = new HashSet<>();
    for (Club c : nearby) visible.add(c.id);
    for (int id : new ArrayList<>(expanded)) {
      if (!visible.contains(id)) {
        closeCard(id);
        continue;
      }
      Club c = clubs.get(id);
      GooglePanel p = panels.get(id);
      if (p != null
          && (!c.title.equals(p.club.title)
              || !c.postal.equals(p.club.postal)
              || !c.street.equals(p.club.street))) {
        p.destroyPanel();
        panels.remove(id);
      }
    }
  }

  void begin(Page next, String title) {
    if (page == Page.NEARBY && scrolling != null) listY = scrolling.getScrollY();
    chartWork.reset();
    lookup++;
    stopGPS();
    if (page == Page.NEARBY) {
      for (GooglePanel p : panels.values()) {
        if (next != Page.NEARBY) p.pause();
        if (p.getParent() instanceof ViewGroup) ((ViewGroup) p.getParent()).removeView(p);
      }
    }
    hideKeys();
    root.removeAllViews();
    page = next;
    statuses.clear();
    summary = null;
    detailSources.clear();
    header = row();
    pad(header, 12, 6, 10, 6);
    root.addView(header, lp(F, W));
    if (next == Page.NEARBY) {
      ImageView logo = image(R.drawable.ic_dumbbell, 36, WHITE);
      logo.setBackground(shape(RED, 12, 0));
      pad(logo, 6, 6, 6, 6);
      LinearLayout.LayoutParams p = lp(dp(36), dp(36));
      p.setMargins(dp(4), 0, dp(9), 0);
      header.addView(logo, p);
    } else add(header, icon(R.drawable.ic_arrowleft, "Back", ink, this::back));
    TextView heading = flex(header, text(title, 21, ink, true));
    heading.setLetterSpacing(-.025f);
    heading.setMinHeight(dp(46));
    scrolling = next == Page.NEARBY ? chartWork.new ClubList() : new ScrollView(this);
    scrolling.setVerticalScrollBarEnabled(false);
    root.addView(scrolling, new LinearLayout.LayoutParams(F, 0, 1f));
    main = column();
    pad(main, 14, 2, 14, 26);
    scrolling.addView(main, new ScrollView.LayoutParams(F, W));
    if (next == Page.NEARBY)
      main.addOnLayoutChangeListener(
          (v, l, t, r, b, ol, ot, or, ob) -> {
            if (v == main && !panels.isEmpty()) chartWork.request();
          });
  }

  void open(Uri uri) {
    if (!"https".equals(uri.getScheme())) return;
    try {
      startActivity(new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE));
    } catch (ActivityNotFoundException e) {
      say("No browser or Maps app is available.");
    }
  }

  List<Club> sorted() {
    ArrayList<Club> result = new ArrayList<>();
    if (current == null) return result;
    for (Club c : clubs.values()) if (c.active) result.add(c);
    result.sort(Comparator.comparingDouble(c -> current.distance(c)));
    return result;
  }

  void select(Spot spot) {
    if (!spot.valid()) {
      say("Choose a valid location.");
      return;
    }
    if (page == Page.SEARCH && prior == Page.EDIT) {
      draft = spot;
      editor();
      return;
    }
    current = spot;
    liveIds.clear();
    lastFetch = 0;
    failed = false;
    clearCards();
    generation++;
    home(0);
    refresh();
  }

  void home(int scroll) {
    begin(Page.NEARBY, "GoodLife Finder");
    add(header, button("Saved", R.drawable.ic_bookmark, ink, 0, this::bookmarks));
    add(header, icon(R.drawable.ic_info, "Sources and privacy", muted, this::about));
    LinearLayout field = row();
    field.setBackground(shape(card, 17, rule));
    pad(field, 3, 3, 3, 3);
    add(main, field);
    TextView choose =
        flex(
            field,
            text(
                current == null ? "City, address or postal code" : current.name,
                15,
                current == null ? muted : ink,
                true));
    choose.setMinHeight(dp(48));
    choose.setMaxLines(2);
    choose.setEllipsize(TextUtils.TruncateAt.END);
    pad(choose, 10, 4, 8, 4);
    choose.setCompoundDrawables(
        draw(current == null ? R.drawable.ic_search : R.drawable.ic_mappin, 20, brand),
        null,
        draw(R.drawable.ic_chevrondown, 16, muted),
        null);
    choose.setCompoundDrawablePadding(dp(8));
    choose.setContentDescription("Search near " + (current == null ? "a location" : current.name));
    action(choose, () -> search(Page.NEARBY));
    View divider = new View(this);
    divider.setBackgroundColor(rule);
    field.addView(divider, lp(1, dp(25)));
    Spot existing = saved.same(current);
    if (current == null)
      add(
          field,
          icon(
              R.drawable.ic_locatefixed,
              "Use my location",
              link,
              () -> {
                search(Page.NEARBY);
                gps();
              }));
    else
      add(
          field,
          button(
              existing == null ? "Save" : "Edit",
              existing == null ? R.drawable.ic_bookmarkplus : R.drawable.ic_bookmarkcheck,
              existing == null ? ink : brand,
              0,
              () -> edit(existing, Page.NEARBY)));
    if (!saved.entries.isEmpty()) {
      HorizontalScrollView strip = new HorizontalScrollView(this);
      strip.setHorizontalScrollBarEnabled(false);
      LinearLayout choices = row();
      strip.addView(choices);
      add(main, strip, 0, 9, 0, 1);
      add(
          choices,
          button(
              "Near me",
              R.drawable.ic_locatefixed,
              link,
              soft,
              () -> {
                search(Page.NEARBY);
                gps();
              }),
          0,
          0,
          7,
          0);
      for (Spot p : saved.entries) {
        boolean active = existing == p;
        TextView chip =
            button(
                p.name,
                p.id.equals(saved.home) ? R.drawable.ic_star : R.drawable.ic_mappin,
                active ? bg : ink,
                active ? ink : card,
                () -> select(p));
        chip.setMaxWidth(dp(180));
        chip.setSingleLine();
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setContentDescription(
            "Switch to " + p.name + (p.id.equals(saved.home) ? ", default" : ""));
        add(choices, chip, 0, 0, 7, 0);
      }
    }
    if (current == null) {
      clearCards();
      LinearLayout intro = box();
      pad(intro, 20, 23, 20, 20);
      add(main, intro, 0, 19, 0, 0);
      ImageView pin = image(R.drawable.ic_mappinned, 42, brand);
      intro.addView(pin, lp(dp(42), dp(42)));
      TextView title = add(intro, text("Find a GoodLife near you", 24, ink, true), 0, 16, 0, 7);
      title.setLetterSpacing(-.03f);
      add(
          intro,
          text(
              "Choose a starting point to compare hours and check popular times at nearby clubs.",
              15,
              muted,
              false));
      add(
          intro,
          primary("Search by address", R.drawable.ic_search, () -> search(Page.NEARBY)),
          0,
          22,
          0,
          8);
      add(
          intro,
          button(
              "Use my location",
              R.drawable.ic_locatefixed,
              link,
              soft,
              () -> {
                search(Page.NEARBY);
                gps();
              }));
      note("No sign-in needed. Save a location to make it your starting point next time.");
      if (!saved.entries.isEmpty())
        add(
            main,
            button("Choose a default location", R.drawable.ic_star, link, 0, this::bookmarks));
      return;
    }
    List<Club> all = sorted(), nearby = new ArrayList<>();
    for (Club c : all) if (current.distance(c) <= range) nearby.add(c);
    LinearLayout counts = add(main, row(), 3, 9, 0, 0);
    flex(
        counts,
        text(
            nearby.size() + (nearby.size() == 1 ? " nearby club" : " nearby clubs"),
            16,
            ink,
            true));
    add(counts, button(range + " km", R.drawable.ic_slidershorizontal, muted, 0, this::radius));
    add(counts, icon(R.drawable.ic_refreshcw, "Refresh clubs and hours", link, this::refresh));
    summary = add(main, text("", 12, muted, false), 3, 0, 2, 12);
    updateSummary();
    if (nearby.isEmpty()) {
      LinearLayout empty = box();
      pad(empty, 15, 17, 15, 17);
      add(main, empty, 0, 0, 0, 11);
      add(empty, text("No clubs within " + range + " km", 17, ink, true));
      add(
          empty,
          text(
              all.isEmpty()
                  ? "Check your connection and refresh."
                  : "Here are the closest clubs in the directory.",
              14,
              muted,
              false),
          0,
          5,
          0,
          0);
      nearby.addAll(all.subList(0, Math.min(3, all.size())));
    }
    retainCards(nearby);
    for (Club c : nearby) {
      LinearLayout cardView = column();
      cardView.setTag(c.id);
      pad(cardView, 14, 0, 14, 4);
      add(main, cardView, 0, 0, 0, 10);
      clubView(c, cardView);
    }
    note(
        "Open more than one club to compare charts. Distances are straight-line estimates. Hours"
            + " come from GoodLife.");
    add(
        main,
        button(
            "Search all GoodLife clubs in Maps",
            R.drawable.ic_externallink,
            link,
            0,
            () ->
                open(
                    Uri.parse(
                        "https://www.google.com/maps/search/?api=1&query="
                            + Uri.encode("GoodLife Fitness near " + current.address)))));
    if (scroll > 0) {
      ScrollView list = scrolling;
      list.post(
          () -> {
            if (list == scrolling) list.scrollTo(0, scroll);
          });
    }
  }

  void radius() {
    int[] sizes = {5, 10, 15, 25, 50, 100, 250};
    String[] names = new String[sizes.length];
    int checked = 0;
    for (int i = 0; i < sizes.length; i++) {
      names[i] = sizes[i] + " km";
      if (sizes[i] == range) checked = i;
    }
    new AlertDialog.Builder(this)
        .setTitle("Search radius")
        .setSingleChoiceItems(
            names,
            checked,
            (d, i) -> {
              range = sizes[i];
              prefs.edit().putInt("radius", range).apply();
              d.dismiss();
              home(0);
            })
        .setNegativeButton("Cancel", null)
        .show();
  }

  void clubView(Club c, LinearLayout b) {
    b.removeAllViews();
    boolean open = expanded.contains(c.id);
    int fg = open ? WHITE : ink, sub = open ? MIST : muted;
    b.setBackground(shape(open ? DARK : card, 19, open ? 0 : rule));
    LinearLayout top = add(b, column());
    pad(top, 1, 14, 1, 2);
    LinearLayout title = add(top, row());
    TextView name = flex(title, text(c.name(), 18, fg, true));
    name.setLetterSpacing(-.02f);
    double km = current.distance(c);
    add(
        title,
        text(
            km < .1 ? "< 100 m" : String.format(Locale.US, km < 100 ? "%.1f km" : "%.0f km", km),
            13,
            sub,
            false),
        7,
        0,
        6,
        0);
    title.addView(
        image(open ? R.drawable.ic_chevronup : R.drawable.ic_chevrondown, 18, sub),
        lp(dp(18), dp(18)));
    add(
        top,
        text(c.street + ", " + c.city + (c.women ? " · Women only" : ""), 13, sub, false),
        0,
        4,
        0,
        0);
    Runnable toggle =
        () -> {
          final Club now = clubs.get(c.id);
          if (now == null || b.getParent() != main || page != Page.NEARBY) return;
          if (expanded.contains(c.id)) {
            closeCard(c.id);
            clubView(now, b);
            return;
          }
          expanded.add(c.id);
          // Only this row changes. Other cards retain their selected weekdays.
          clubView(now, b);
          if (!refreshing && !liveIds.contains(c.id)) fetchSingle(now);
          final ScrollView list = scrolling;
          b.post(
              () -> {
                if (list != scrolling || !expanded.contains(c.id) || b.getParent() != main) return;
                int topY = b.getTop(), viewHeight = list.getHeight();
                int target =
                    topY + Math.min(dp(300), Math.max(0, viewHeight - dp(16))) - viewHeight;
                if (target > list.getScrollY()) list.scrollTo(0, target);
              });
        };
    action(top, toggle);
    LinearLayout foot = add(b, row());
    TextView hours = flex(foot, text("", 13, green, true));
    hours.setMinHeight(dp(43));
    hours.setCompoundDrawablePadding(dp(4));
    hours.setMaxLines(2);
    action(hours, () -> hours(clubs.get(c.id)));
    statuses.put(c.id, hours);
    setStatus(c, hours);
    if (!open) {
      TextView times = button("Popular times", R.drawable.ic_chartnoaxescolumn, link, 0, toggle);
      times.setTextSize(12);
      pad(times, 5, 7, 0, 7);
      add(foot, times);
    } else {
      TextView week =
          button("All hours", R.drawable.ic_clock3, BLUE, 0, () -> hours(clubs.get(c.id)));
      week.setTextSize(12);
      pad(week, 5, 7, 0, 7);
      add(foot, week);
      line(b, 0xff3a424e, 0, 12);
      GooglePanel panel = panels.get(c.id);
      if (panel == null) {
        panel = new GooglePanel(this, c);
        panels.put(c.id, panel);
      } else if (panel.getParent() instanceof ViewGroup)
        ((ViewGroup) panel.getParent()).removeView(panel);
      add(b, panel);
      if (panel.paused && foreground) panel.resume();
      chartWork.request();
      detailSources.put(c.id, add(b, text(source(c), 12, MIST, false), 1, 8, 1, 5));
      LinearLayout links = add(b, row());
      flex(
          links,
          button(
              "Directions",
              R.drawable.ic_navigation,
              BLUE,
              0,
              () -> open(GooglePanel.directions(c))));
      flex(
          links,
          button(
              "Club page",
              R.drawable.ic_externallink,
              BLUE,
              0,
              () -> open(Uri.parse(BASE + "/clubs/club." + c.id + ".html"))));
    }
  }

  String source(Club c) {
    Long stamp = stamps.get(c.id);
    if (liveIds.contains(c.id) && stamp != null)
      return "GoodLife hours updated "
          + Instant.ofEpochMilli(stamp).atZone(ZoneId.systemDefault()).format(TIME);
    return c.special.containsKey(LocalDate.now(c.zone))
        ? "Saved GoodLife hours · Check for changes"
        : "Regular hours · Holidays may vary";
  }

  void setStatus(Club c, TextView v) {
    ZonedDateTime now = ZonedDateTime.now(c.zone);
    int color =
        c.isOpen(now)
            ? (expanded.contains(c.id) ? 0xff85e3b9 : green)
            : (expanded.contains(c.id) ? 0xffff9aa4 : alert);
    String state = c.status(now);
    if (!c.special.containsKey(now.toLocalDate())) state = "Usual · " + state;
    if (!state.contentEquals(v.getText())) v.setText(state);
    if (color != v.getCurrentTextColor()) v.setTextColor(color);
    String description = state + ". Weekly hours for " + c.title;
    if (!TextUtils.equals(description, v.getContentDescription()))
      v.setContentDescription(description);
  }

  void updateClock(Club c) {
    TextView status = statuses.get(c.id), detail = detailSources.get(c.id);
    if (status != null) setStatus(c, status);
    if (detail != null) {
      String text = source(c);
      if (!text.contentEquals(detail.getText())) detail.setText(text);
    }
  }

  void updateClocks() {
    for (int id : statuses.keySet()) if (clubs.containsKey(id)) updateClock(clubs.get(id));
    updateSummary();
  }

  void updateSummary() {
    if (summary == null) return;
    String value =
        refreshing
            ? "Checking GoodLife hours…"
            : failed
                ? "Refresh unavailable · Showing saved or regular hours"
                : lastFetch > 0
                    ? "GoodLife hours updated "
                        + Instant.ofEpochMilli(lastFetch)
                            .atZone(ZoneId.systemDefault())
                            .format(TIME)
                        + " · Nearest first"
                    : "GoodLife club directory · Nearest first";
    if (!value.contentEquals(summary.getText())) summary.setText(value);
  }

  void hours(Club c) {
    hourId = c.id;
    begin(Page.HOURS, "Club hours");
    add(main, text(c.name(), 22, ink, true), 2, 8, 2, 4);
    add(main, text(c.address(), 14, muted, false), 2, 0, 2, 16);
    LinearLayout box = box();
    add(main, box);
    LocalDate date = LocalDate.now(c.zone);
    boolean changed = false;
    for (int n = 0; n < 7; n++) {
      LocalDate d = date.plusDays(n);
      Hours h = c.hours(d);
      if (n > 0) line(box, rule, 0, 0);
      LinearLayout row = row();
      pad(row, 13, 15, 13, 15);
      if (n == 0) row.setBackground(shape(soft, 16, 0));
      add(box, row);
      String day = n == 0 ? "Today" : d.format(SHORT_DAY);
      boolean special = h != null && h.special;
      changed |= special;
      flex(row, text(day + (special ? " *" : ""), 14, n == 0 ? link : ink, n == 0));
      add(
          row,
          text(
              h == null ? "Check club" : h.text(),
              14,
              h != null && h.closed() ? alert : ink,
              n == 0));
    }
    if (changed) note("* Special hours reported by GoodLife.");
    note(source(c) + ". Times are local to the club.");
    add(
        main,
        button(
            "Check the GoodLife club page",
            R.drawable.ic_externallink,
            link,
            soft,
            () -> open(Uri.parse(BASE + "/clubs/club." + c.id + ".html"))),
        0,
        12,
        0,
        0);
  }

  // Discard results from an older location, even when they finish during a fling.
  void refresh() {
    if (current == null || !initialized) return;
    final Spot point = current;
    final int request = ++generation;
    refreshing = true;
    failed = false;
    liveIds.clear();
    updateClocks();
    loadingHours.clear();
    io.execute(
        () -> {
          List<Club> fetched = null;
          try {
            fetched = Directory.fetch(Directory.nearby(point.lat, point.lon));
          } catch (Exception ignored) {
          }
          List<Club> data = fetched;
          ui.post(
              () ->
                  chartWork.afterScroll(
                      () -> {
                        if (request != generation || isDestroyed()) return;
                        refreshing = false;
                        failed = data == null || data.isEmpty();
                        if (!failed) {
                          lastFetch = System.currentTimeMillis();
                          boolean changed = merge(data);
                          if (page == Page.NEARBY && changed) home(scrolling.getScrollY());
                        }
                        updateClocks();
                        if (page == Page.HOURS && clubs.containsKey(hourId))
                          hours(clubs.get(hourId));
                        for (int id : expanded)
                          if (!liveIds.contains(id) && clubs.containsKey(id))
                            fetchSingle(clubs.get(id));
                      }));
        });
  }

  boolean merge(List<Club> data) {
    boolean changed = false;
    long now = System.currentTimeMillis();
    SharedPreferences.Editor write = cache.edit();
    for (Club c : data) {
      if (c.special.isEmpty() && c.active) continue;
      Club previous = clubs.put(c.id, c);
      liveIds.add(c.id);
      stamps.put(c.id, now);
      if (previous == null
          || previous.active != c.active
          || !c.street.equals(previous.street)
          || !c.title.equals(previous.title)
          || distance(c.lat, c.lon, previous.lat, previous.lon) > .05) changed = true;
      try {
        write.putString("c" + c.id, c.raw.put("synced", now).toString());
      } catch (JSONException ignored) {
      }
    }
    write.apply();
    return changed;
  }

  void fetchSingle(Club c) {
    if (!loadingHours.add(c.id)) return;
    int request = generation;
    io.execute(
        () -> {
          try {
            List<Club> data = Directory.fetch(Directory.exact(c));
            if (data.size() != 1 || data.get(0).id != c.id) return;
            ui.post(
                () ->
                    chartWork.afterScroll(
                        () -> {
                          if (isDestroyed() || request != generation) return;
                          merge(data);
                          updateClock(clubs.get(c.id));
                          if (page == Page.HOURS && hourId == c.id) hours(clubs.get(c.id));
                        }));
          } catch (Exception ignored) {
          } finally {
            ui.post(
                () -> {
                  if (request == generation) loadingHours.remove(c.id);
                });
          }
        });
  }

  EditText input(String hint, String value) {
    EditText e = new EditText(this);
    e.setTextSize(16);
    e.setTextColor(ink);
    e.setHintTextColor(muted);
    e.setSingleLine();
    e.setHint(hint);
    e.setContentDescription(hint);
    e.setInputType(
        InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_FLAG_CAP_WORDS
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    e.setText(value);
    e.setMinHeight(dp(52));
    pad(e, 14, 10, 12, 10);
    e.setBackground(shape(card, 14, rule));
    return e;
  }

  LinearLayout option(int id, String title, String subtitle, Runnable r) {
    LinearLayout row = row();
    pad(row, 12, 10, 10, 10);
    row.setMinimumHeight(dp(56));
    row.addView(image(id, 21, link), lp(dp(21), dp(21)));
    LinearLayout label = flex(row, column());
    pad(label, 12, 0, 8, 0);
    add(label, text(title, 15, ink, true));
    if (!subtitle.isEmpty()) add(label, text(subtitle, 13, muted, false), 0, 3, 0, 0);
    row.addView(image(R.drawable.ic_chevronright, 18, muted), lp(dp(18), dp(18)));
    action(row, r);
    return row;
  }

  void search(Page from) {
    prior = from;
    begin(Page.SEARCH, from == Page.EDIT ? "Change location" : "Search near");
    LinearLayout bar = add(main, row(), 0, 5, 0, 9);
    query = flex(bar, input("City, address or postal code", ""));
    query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
    query.setFilters(new InputFilter[] {new InputFilter.LengthFilter(170)});
    query.setOnEditorActionListener(
        (v, id, event) -> {
          if (event == null || event.getAction() == KeyEvent.ACTION_DOWN) submit();
          return true;
        });
    ImageView go = icon(R.drawable.ic_search, "Search", WHITE, this::submit);
    go.setBackground(shape(0xffd5203b, 14, 0));
    LinearLayout.LayoutParams p = lp(dp(51), dp(51));
    p.leftMargin = dp(7);
    bar.addView(go, p);
    add(
        add(main, box()),
        option(
            R.drawable.ic_locatefixed,
            "Use my location",
            "Only while finding nearby clubs",
            this::gps));
    searchNote =
        add(
            main,
            text(
                "Enter a Canadian address, a city or latitude and longitude. You can also search by"
                    + " club name.",
                13,
                muted,
                false),
            3,
            12,
            3,
            5);
    suggestions = add(main, column());
    query.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          public void onTextChanged(CharSequence s, int start, int before, int count) {}

          public void afterTextChanged(Editable s) {
            lookup++;
            stopGPS();
            searchNote.setText("Tap Search for an address or select a starting point below.");
            suggest(s.toString().trim());
          }
        });
    suggest("");
    query.requestFocus();
  }

  String norm(String text) {
    return text.toLowerCase(Locale.CANADA)
        .replace(" & ", " and ")
        .replace(",", "")
        .replace(".", "")
        .trim();
  }

  void suggest(String term) {
    suggestions.removeAllViews();
    String key = norm(term);
    LinearLayout choices = box();
    for (Spot spot : saved.entries) {
      if (!key.isEmpty() && !norm(spot.name + " " + spot.address).contains(key)) continue;
      if (choices.getChildCount() > 0) line(choices, rule, 0, 0);
      add(
          choices,
          option(
              spot.id.equals(saved.home) ? R.drawable.ic_star : R.drawable.ic_bookmark,
              spot.name,
              spot.address,
              () -> select(spot)));
    }
    if (choices.getChildCount() > 0) {
      add(suggestions, text("Saved locations", 15, ink, true), 3, 9, 3, 9);
      add(suggestions, choices);
    }
    if (key.length() < 2) return;
    LinearLayout gyms = box();
    int count = 0;
    for (Club c : clubs.values()) {
      if (!c.active) continue;
      if (!norm(c.name() + " " + c.title + " " + c.address() + " " + c.postal).contains(key)
          && !norm(c.postal).replace(" ", "").contains(key.replace(" ", ""))) continue;
      if (count++ >= 7) break;
      if (gyms.getChildCount() > 0) line(gyms, rule, 0, 0);
      add(
          gyms,
          option(
              R.drawable.ic_mappin,
              c.title,
              c.address(),
              () -> select(new Spot(c.address(), c.lat, c.lon))));
    }
    if (gyms.getChildCount() > 0) {
      add(suggestions, text("Use a club as the starting point", 15, ink, true), 3, 12, 3, 9);
      add(suggestions, gyms);
    }
  }

  void submit() {
    String term = query.getText().toString().trim();
    if (term.isEmpty()) {
      query.setError("Enter a location");
      return;
    }
    stopGPS();
    hideKeys();
    for (Spot spot : saved.entries)
      if (spot.name.equalsIgnoreCase(term)) {
        select(spot);
        return;
      }
    String[] parts = term.split(",");
    if (parts.length == 2)
      try {
        Spot coords = new Spot(term, Double.parseDouble(parts[0]), Double.parseDouble(parts[1]));
        if (coords.valid()) select(coords);
        else searchNote.setText("Those coordinates are outside the valid range.");
        return;
      } catch (NumberFormatException ignored) {
      }
    int request = ++lookup;
    searchNote.setText("Finding the address…");
    io.execute(
        () -> {
          List<Spot> results = new ArrayList<>();
          try {
            if (Geocoder.isPresent()) {
              List<Address> addresses =
                  new Geocoder(this, Locale.CANADA).getFromLocationName(term, 8, 40, -149, 84, -50);
              if (addresses != null)
                for (Address address : addresses) {
                  if (!address.hasLatitude()
                      || !address.hasLongitude()
                      || (address.getCountryCode() != null
                          && !"CA".equalsIgnoreCase(address.getCountryCode()))) continue;
                  String line = address.getAddressLine(0);
                  Spot s =
                      new Spot(
                          line == null ? term : line,
                          address.getLatitude(),
                          address.getLongitude());
                  if (s.valid() && results.stream().noneMatch(row -> row.address.equals(s.address)))
                    results.add(s);
                }
            }
          } catch (Exception ignored) {
          }
          ui.post(
              () -> {
                if (request != lookup || page != Page.SEARCH || isDestroyed()) return;
                lookup++;
                if (results.isEmpty()) {
                  searchNote.setText(
                      "Android couldn’t find this address. Try adding the city and province, enter"
                          + " coordinates, or select a club below.");
                  return;
                }
                if (results.size() == 1) {
                  select(results.get(0));
                  return;
                }
                searchNote.setText("Choose the matching address.");
                suggestions.removeAllViews();
                LinearLayout options = add(suggestions, box());
                for (Spot spot : results) {
                  if (options.getChildCount() > 0) line(options, rule, 0, 0);
                  add(options, option(R.drawable.ic_mappin, spot.address, "", () -> select(spot)));
                }
              });
        });
    ui.postDelayed(
        () -> {
          if (request == lookup && page == Page.SEARCH)
            searchNote.setText(
                "Address lookup is taking longer than usual. You can also use GPS or choose a club"
                    + " below.");
        },
        12000);
  }

  boolean granted(String permission) {
    return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
  }

  void gps() {
    if (page != Page.SEARCH) return;
    hideKeys();
    stopGPS();
    final int request = ++lookup;
    if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(
          new String[] {
            Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION
          },
          REQUEST_LOCATION);
      return;
    }
    if (manager == null || !manager.isLocationEnabled()) {
      searchNote.setText("Location is off. Turn it on or enter an address.");
      return;
    }
    searchNote.setText("Getting your current location…");
    listener =
        new LocationListener() {
          public void onLocationChanged(Location location) {
            if (request == lookup && page == Page.SEARCH && listener == this) located(location);
          }

          public void onStatusChanged(String provider, int status, Bundle extras) {}

          public void onProviderDisabled(String provider) {}

          public void onProviderEnabled(String provider) {}
        };
    Location latest = null;
    int providers = 0;
    for (String provider : new String[] {"fused", "network", "gps"}) {
      try {
        if (!manager.isProviderEnabled(provider)) continue;
        Location last = manager.getLastKnownLocation(provider);
        if (last != null
            && SystemClock.elapsedRealtimeNanos() - last.getElapsedRealtimeNanos()
                < 120_000_000_000L
            && (latest == null
                || last.getElapsedRealtimeNanos() > latest.getElapsedRealtimeNanos()))
          latest = last;
        manager.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper());
        providers++;
      } catch (SecurityException | IllegalArgumentException ignored) {
      }
    }
    if (latest != null) located(latest);
    else if (providers == 0) {
      stopGPS();
      searchNote.setText("Location isn’t available. Search by address instead.");
    } else
      ui.postDelayed(
          () -> {
            if (request == lookup && listener != null && page == Page.SEARCH) {
              stopGPS();
              searchNote.setText("No location fix yet. Try again or enter an address.");
            }
          },
          18000);
  }

  void located(Location location) {
    stopGPS();
    select(new Spot("Current location", location.getLatitude(), location.getLongitude()));
  }

  void stopGPS() {
    if (listener != null && manager != null)
      try {
        manager.removeUpdates(listener);
      } catch (SecurityException ignored) {
      }
    listener = null;
  }

  @Override
  public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(code, permissions, results);
    if (code == REQUEST_LOCATION && page == Page.SEARCH) {
      if (granted(Manifest.permission.ACCESS_COARSE_LOCATION)
          || granted(Manifest.permission.ACCESS_FINE_LOCATION)) gps();
      else
        searchNote.setText(
            "Location permission is optional. Enter an address or select a club below.");
    }
  }

  void addPlace() {
    editing = draft = null;
    draftLabel = null;
    draftDefault = null;
    editFrom = Page.SAVED;
    search(Page.EDIT);
  }

  void bookmarks() {
    begin(Page.SAVED, "Saved locations");
    add(header, icon(R.drawable.ic_plus, "Add location", link, this::addPlace));
    if (saved.entries.isEmpty()) {
      LinearLayout empty = box();
      pad(empty, 16, 18, 16, 18);
      add(main, empty, 0, 10, 0, 0);
      add(empty, text("No saved locations yet", 18, ink, true));
      add(
          empty,
          text(
              "Save a starting point and it will appear here and above the club list.",
              14,
              muted,
              false),
          0,
          7,
          0,
          0);
    } else
      for (Spot spot : saved.entries) {
        boolean active = saved.home.equals(spot.id);
        LinearLayout b = add(main, box(), 0, 8, 0, 3);
        add(
            b,
            option(
                active ? R.drawable.ic_star : R.drawable.ic_bookmark,
                spot.name,
                spot.address,
                () -> select(spot)));
        line(b, rule, 0, 0);
        LinearLayout actions = add(b, row());
        flex(
            actions,
            button(
                active ? "Default" : "Set as default",
                active ? R.drawable.ic_circlecheck : R.drawable.ic_star,
                active ? green : link,
                0,
                () -> {
                  saved.chooseDefault(spot);
                  say(active ? "Default cleared" : "Opens at " + spot.name);
                  bookmarks();
                }));
        add(
            actions,
            icon(R.drawable.ic_pencil, "Edit " + spot.name, muted, () -> edit(spot, Page.SAVED)));
        add(actions, icon(R.drawable.ic_trash2, "Delete " + spot.name, alert, () -> remove(spot)));
      }
    add(main, primary("Add a location", R.drawable.ic_plus, this::addPlace), 0, 15, 0, 0);
    note(
        "Your default opens on a fresh launch. Tap a saved place to switch for this session."
            + " Locations stay on this phone.");
  }

  void edit(Spot spot, Page from) {
    editing = spot;
    draft = spot == null ? current : spot;
    editFrom = from;
    editor();
  }

  void editor() {
    if (draft == null) {
      bookmarks();
      return;
    }
    begin(Page.EDIT, editing == null ? "Save location" : "Edit location");
    LinearLayout point = add(main, box(), 0, 8, 0, 0);
    section("Location name");
    EditText label =
        add(
            main,
            input(
                "Home, work or another name",
                draftLabel != null ? draftLabel : editing == null ? "" : editing.name));
    label.setFilters(new InputFilter[] {new InputFilter.LengthFilter(50)});
    CheckBox makeDefault = add(main, new CheckBox(this), 0, 12, 0, 0);
    makeDefault.setText("Open here by default");
    makeDefault.setTextColor(ink);
    makeDefault.setTextSize(15);
    makeDefault.setMinHeight(dp(50));
    makeDefault.setChecked(
        draftDefault != null
            ? draftDefault
            : editing == null ? saved.entries.isEmpty() : editing.id.equals(saved.home));
    draftLabel = null;
    draftDefault = null;
    String hint =
        "Current location".equals(draft.address)
            ? String.format(Locale.US, "%.5f, %.5f · Change", draft.lat, draft.lon)
            : "Change location";
    add(
        point,
        option(
            R.drawable.ic_mappin,
            draft.address,
            hint,
            () -> {
              draftLabel = label.getText().toString();
              draftDefault = makeDefault.isChecked();
              search(Page.EDIT);
            }));
    Runnable save =
        () -> {
          String name = label.getText().toString().trim();
          if (name.isEmpty()) {
            label.setError("Give this location a name");
            return;
          }
          for (Spot s : saved.entries)
            if (s != editing && name.equalsIgnoreCase(s.name)) {
              label.setError("That name is already in use");
              return;
            }
          boolean replace = current != null && editing != null && current.id.equals(editing.id);
          Spot s =
              saved.save(editing == null ? "" : editing.id, name, draft, makeDefault.isChecked());
          say(s.name + " saved");
          if (editFrom == Page.SAVED && editing != null) {
            if (replace) {
              current = s;
              clearCards();
              refresh();
            }
            bookmarks();
          } else select(s);
        };
    label.setImeOptions(EditorInfo.IME_ACTION_DONE);
    label.setOnEditorActionListener(
        (v, id, event) -> {
          if (event == null || event.getAction() == KeyEvent.ACTION_DOWN) save.run();
          return true;
        });
    add(
        main,
        primary(editing == null ? "Save location" : "Save changes", R.drawable.ic_bookmark, save),
        0,
        15,
        0,
        0);
    if (editing != null)
      add(
          main,
          button("Delete location", R.drawable.ic_trash2, alert, 0, () -> remove(editing)),
          0,
          10,
          0,
          0);
    note("Saved on this phone. A saved GPS point stays fixed when you move.");
  }

  void remove(Spot p) {
    new AlertDialog.Builder(this)
        .setTitle("Delete " + p.name + "?")
        .setMessage("This removes it from your saved locations and quick switches.")
        .setPositiveButton(
            "Delete",
            (d, i) -> {
              saved.delete(p);
              if (current != null && current.id.equals(p.id)) {
                generation++;
                refreshing = false;
                current = saved.find(saved.home);
                clearCards();
                lastFetch = 0;
                liveIds.clear();
                if (current != null) refresh();
              }
              if (page == Page.SAVED || editFrom == Page.SAVED) bookmarks();
              else home(listY);
            })
        .setNegativeButton("Cancel", null)
        .show();
  }

  void about() {
    begin(Page.ABOUT, "Sources and privacy");
    section("No account required");
    note(
        "Your saved names, addresses and coordinates stay in private app storage. Delete them under"
            + " Saved. There is no account, analytics service or background location access.");
    section("Location and hours");
    note(
        "Android’s address service handles typed searches. GPS runs when you choose it. GoodLife"
            + " receives coordinates rounded to two decimal places for nearby searches. Directions"
            + " and Maps links open externally when tapped.");
    note(
        "Distances are straight-line estimates. Hours use the club’s time zone. If a refresh fails,"
            + " the app shows saved or usual hours. Check for holiday changes.");
    section("Popular times");
    note(
        "Opening a card loads Google Search for the club. The app checks the club name or address"
            + " and fits the chart to the card. You can try by address if a chart is missing. Your"
            + " saved location labels stay out of the query.");
    note(
        "Bars show typical activity. Only a reading marked Live by Google describes current"
            + " activity. Google may require verification, or the chart may be unavailable.");
    note(
        "You can attach a screenshot. The area you crop stays in private storage until you remove"
            + " or replace it. Tap the image or bookmark to manage it.");
    section("GoodLife Finder · 1.4.0");
    note(
        "Independent club finder. Club data comes from GoodLife Fitness Canada. The bundled"
            + " directory was collected on December 24, 2026.");
    add(
        main,
        button(
            "Icon licences",
            R.drawable.ic_info,
            link,
            soft,
            () -> {
              try {
                new AlertDialog.Builder(this)
                    .setTitle("Lucide")
                    .setMessage(Directory.read(getAssets().open("Lucide-LICENSE.txt"), 30000))
                    .setPositiveButton("Close", null)
                    .show();
              } catch (Exception ignored) {
                say("Licence text unavailable.");
              }
            }),
        0,
        14,
        0,
        0);
  }
}
