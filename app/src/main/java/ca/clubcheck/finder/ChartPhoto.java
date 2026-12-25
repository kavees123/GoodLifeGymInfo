package ca.clubcheck.finder;

import static ca.clubcheck.finder.MainActivity.*;

import android.app.AlertDialog;
import android.graphics.*;
import android.net.Uri;
import android.util.AtomicFile;
import android.view.*;
import android.widget.*;
import java.io.*;

/** Optional, device-only reference image. The browser has no access to this file. */
final class ChartPhoto {
  private ChartPhoto() {}

  private static File path(MainActivity a, Directory.Club c) {
    return new File(a.getNoBackupFilesDir(), "chart-" + c.id + ".png");
  }

  static boolean exists(MainActivity a, Directory.Club c) {
    return path(a, c).isFile();
  }

  static long savedAt(MainActivity a, Directory.Club c) {
    return path(a, c).lastModified();
  }

  static void delete(MainActivity a, Directory.Club c) {
    new AtomicFile(path(a, c)).delete();
  }

  static Bitmap get(MainActivity a, Directory.Club c) {
    try (InputStream in = new AtomicFile(path(a, c)).openRead()) {
      return BitmapFactory.decodeStream(in);
    } catch (IOException | OutOfMemoryError error) {
      return null;
    }
  }

  static Bitmap read(MainActivity a, Uri uri) {
    if (uri == null || !"content".equals(uri.getScheme()) || uri.getAuthority() == null)
      return null;
    try {
      BitmapFactory.Options options = new BitmapFactory.Options();
      options.inJustDecodeBounds = true;
      try (InputStream in = a.getContentResolver().openInputStream(uri)) {
        BitmapFactory.decodeStream(in, null, options);
      }
      if (options.outHeight < 25
          || options.outWidth < 50
          || Math.max(options.outHeight, options.outWidth) > 32000) return null;
      options.inJustDecodeBounds = false;
      options.inSampleSize = 1;
      while (options.outWidth / options.inSampleSize > 2048
          || options.outHeight / options.inSampleSize > 3300
          || (long) (options.outWidth / options.inSampleSize)
                  * (options.outHeight / options.inSampleSize)
              > 4100000) options.inSampleSize *= 2;
      try (InputStream in = a.getContentResolver().openInputStream(uri)) {
        return BitmapFactory.decodeStream(in, null, options);
      }
    } catch (IOException | RuntimeException | OutOfMemoryError e) {
      return null;
    }
  }

  static boolean save(MainActivity a, Directory.Club c, Bitmap original, Rect r) {
    if (original == null
        || r == null
        || r.width() < 1
        || r.height() < 1
        || r.left < 0
        || r.top < 0
        || r.right > original.getWidth()
        || r.bottom > original.getHeight()) return false;
    AtomicFile dest = new AtomicFile(path(a, c));
    FileOutputStream out = null;
    try {
      Bitmap cropped = Bitmap.createBitmap(original, r.left, r.top, r.width(), r.height());
      out = dest.startWrite();
      if (!cropped.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException();
      dest.finishWrite(out);
      return true;
    } catch (Exception | OutOfMemoryError bad) {
      if (out != null) dest.failWrite(out);
      return false;
    }
  }

  static void preview(MainActivity a, Directory.Club club, Uri uri) {
    a.io.execute(
        () -> {
          Bitmap bitmap = read(a, uri);
          a.ui.post(
              () -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                if (bitmap == null || !a.panels.containsKey(club.id)) {
                  a.finishPicture();
                  a.say("Choose an image of the Popular times chart.");
                  return;
                }
                LinearLayout body = a.column();
                a.pad(body, 16, 6, 16, 0);
                a.add(
                    body,
                    a.text(
                        "Drag the edges to keep only the chart. This image stays on your phone and"
                            + " won’t update live.",
                        13,
                        a.muted,
                        false),
                    4,
                    5,
                    4,
                    8);
                Crop crop = new Crop(a, bitmap);
                int available = a.getResources().getDisplayMetrics().heightPixels;
                int room =
                    Math.max(
                        a.dp(115),
                        Math.min(a.dp(440), Math.min(available / 2, available - a.dp(280))));
                body.addView(crop, a.lp(F, room));
                AlertDialog dialog =
                    new AlertDialog.Builder(a)
                        .setTitle(club.name())
                        .setView(body)
                        .setNegativeButton("Cancel", null)
                        .setNeutralButton("Reset", null)
                        .setPositiveButton("Save chart", null)
                        .create();
                dialog.setOnDismissListener(d -> a.finishPicture());
                dialog.show();
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> crop.reset());
                dialog
                    .getButton(AlertDialog.BUTTON_POSITIVE)
                    .setOnClickListener(
                        v -> {
                          Rect rect = crop.selected();
                          if (rect.width() < rect.height() * .85f) {
                            a.say("Crop the screenshot to the chart area.");
                            return;
                          }
                          v.setEnabled(false);
                          dialog.dismiss();
                          a.io.execute(
                              () -> {
                                boolean ok = save(a, club, bitmap, rect);
                                a.ui.post(
                                    () -> {
                                      if (a.isFinishing() || a.isDestroyed()) return;
                                      if (!ok) {
                                        a.say("Couldn’t save this image.");
                                        return;
                                      }
                                      GooglePanel panel = a.panels.get(club.id);
                                      if (panel != null) panel.loadImage();
                                      a.say("Chart saved on this phone.");
                                    });
                              });
                        });
              });
        });
  }

  static final class Crop extends View {
    final MainActivity a;
    final Bitmap bmp;
    final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    final RectF bounds = new RectF(), area = new RectF();
    int edges;
    float lastX, lastY;

    Crop(MainActivity a, Bitmap bmp) {
      super(a);
      this.a = a;
      this.bmp = bmp;
      setContentDescription(
          "Drag any edge to select your chart. Use Reset to select the full image.");
      setFocusable(true);
      setClickable(true);
      setBackgroundColor(0xff10131a);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
      float scale =
          Math.min((w - a.dp(14) * 2f) / bmp.getWidth(), (h - a.dp(14) * 2f) / bmp.getHeight());
      float halfW = bmp.getWidth() * scale / 2, halfH = bmp.getHeight() * scale / 2;
      bounds.set(w / 2f - halfW, h / 2f - halfH, w / 2f + halfW, h / 2f + halfH);
      reset();
    }

    void reset() {
      area.set(bounds);
      invalidate();
    }

    int x(float n) {
      return Math.min(
          bmp.getWidth(),
          Math.max(0, Math.round((n - bounds.left) * bmp.getWidth() / bounds.width())));
    }

    int y(float n) {
      return Math.min(
          bmp.getHeight(),
          Math.max(0, Math.round((n - bounds.top) * bmp.getHeight() / bounds.height())));
    }

    Rect selected() {
      return new Rect(x(area.left), y(area.top), x(area.right), y(area.bottom));
    }

    @Override
    protected void onDraw(Canvas canvas) {
      super.onDraw(canvas);
      paint.setStyle(Paint.Style.FILL);
      paint.setColor(WHITE);
      canvas.drawBitmap(bmp, null, bounds, paint);
      canvas.save();
      canvas.clipOutRect(area);
      canvas.drawColor(0xa8000000);
      canvas.restore();
      paint.setColor(0xff93c6ff);
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeWidth(a.dp(2));
      canvas.drawRect(area, paint);
      paint.setStrokeWidth(a.dp(6));
      paint.setStrokeCap(Paint.Cap.ROUND);
      float cx = area.centerX(), cy = area.centerY(), n = a.dp(11);
      canvas.drawLine(cx - n, area.top, cx + n, area.top, paint);
      canvas.drawLine(cx - n, area.bottom, cx + n, area.bottom, paint);
      canvas.drawLine(area.left, cy - n, area.left, cy + n, paint);
      canvas.drawLine(area.right, cy - n, area.right, cy + n, paint);
    }

    @Override
    public boolean performClick() {
      super.performClick();
      reset();
      return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
      float x = event.getX(), y = event.getY(), margin = a.dp(22), min = a.dp(25);
      switch (event.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          getParent().requestDisallowInterceptTouchEvent(true);
          edges = 0;
          lastX = x;
          lastY = y;
          if (Math.abs(x - area.left) < margin) edges |= 1;
          else if (Math.abs(x - area.right) < margin) edges |= 2;
          if (Math.abs(y - area.top) < margin) edges |= 4;
          else if (Math.abs(y - area.bottom) < margin) edges |= 8;
          break;
        case MotionEvent.ACTION_MOVE:
          if (edges == 0)
            area.offset(
                Math.max(bounds.left - area.left, Math.min(x - lastX, bounds.right - area.right)),
                Math.max(bounds.top - area.top, Math.min(y - lastY, bounds.bottom - area.bottom)));
          else {
            if ((edges & 1) != 0) area.left = Math.max(bounds.left, Math.min(area.right - min, x));
            if ((edges & 2) != 0) area.right = Math.min(bounds.right, Math.max(area.left + min, x));
            if ((edges & 4) != 0) area.top = Math.max(bounds.top, Math.min(area.bottom - min, y));
            if ((edges & 8) != 0)
              area.bottom = Math.min(bounds.bottom, Math.max(area.top + min, y));
          }
          lastX = x;
          lastY = y;
          invalidate();
          break;
        case MotionEvent.ACTION_UP:
        case MotionEvent.ACTION_CANCEL:
          getParent().requestDisallowInterceptTouchEvent(false);
          break;
      }
      return true;
    }
  }
}
