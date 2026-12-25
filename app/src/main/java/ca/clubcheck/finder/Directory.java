package ca.clubcheck.finder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

/** Maps the bundled club list and the two GoodLife response formats to one model. */
final class Directory {
  private Directory() {}

  static final String BASE = "https://www.goodlifefitness.com";
  static final String FIND =
      "/content/goodlife/en/clubs/jcr:content/root/responsivegrid/responsivegrid_1015243366/findaclub.ClubByMapBounds.";
  static final String DETAILS =
      "/content/experience-fragments/goodlife/header/master/jcr:content/root/responsivegrid/header.GetClubsWithDetails.";
  static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US);
  static final DateTimeFormatter SHORT_TIME = DateTimeFormatter.ofPattern("h a", Locale.US);
  static final DateTimeFormatter SHORT_DAY =
      DateTimeFormatter.ofPattern("EEE, MMM d", Locale.CANADA);
  static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE", Locale.CANADA);

  static String format(int minutes) {
    if (minutes == 1440) return "midnight";
    return LocalTime.of(minutes / 60, minutes % 60).format(minutes % 60 == 0 ? SHORT_TIME : TIME);
  }

  static double distance(double lat1, double lon1, double lat2, double lon2) {
    double y = Math.sin(Math.toRadians(lat1 - lat2) / 2);
    double x = Math.sin(Math.toRadians(lon1 - lon2) / 2);
    double h = y * y + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * x * x;
    return 12742 * Math.asin(Math.sqrt(Math.min(1, h)));
  }

  static String zone(String name, String province) {
    if (name.contains("Newfoundland") || province.equals("NL")) return "America/St_Johns";
    if (name.contains("Atlantic") || province.matches("NB|NS|PE")) return "America/Halifax";
    if (name.contains("Saskatchewan") || province.equals("SK")) return "America/Regina";
    if (name.contains("Central") || province.equals("MB")) return "America/Winnipeg";
    if (name.contains("Mountain") || province.equals("AB")) return "America/Edmonton";
    if (name.contains("Pacific") || province.equals("BC")) return "America/Vancouver";
    return "America/Toronto";
  }

  static final class Hours {
    final int start, end;
    final boolean special;

    Hours(int start, int end, boolean special) {
      this.start = start;
      this.end = end;
      this.special = special;
    }

    boolean closed() {
      return start == end;
    }

    boolean all() {
      return start == 0 && end == 1440;
    }

    boolean open(int minute) {
      return !closed() && minute >= start && (minute < end || end < start);
    }

    String text() {
      return closed() ? "Closed" : all() ? "Open 24 hours" : format(start) + " – " + format(end);
    }
  }

  static final class Club {
    final int id;
    final String title, street, city, province, postal;
    final double lat, lon;
    final boolean women, active;
    final ZoneId zone;
    final Hours[] regular = new Hours[7];
    final Map<LocalDate, Hours> special = new HashMap<>();
    final JSONObject raw;

    Club(JSONObject data) throws JSONException, IOException {
      id = data.getInt("ClubNumber");
      JSONObject address = data.optJSONObject("Address"), coords = data.optJSONObject("Coordinate");
      if (address == null) address = data;
      title = data.getString("ClubName").trim();
      street = address.getString("Address1").trim();
      city = address.getString("City").trim();
      province = address.getString("Province").trim();
      postal = address.optString("PostalCode", "").trim();
      lat = coords == null ? data.getDouble("Lat") : coords.getDouble("Latitude");
      lon = coords == null ? data.getDouble("Long") : coords.getDouble("Longitude");
      if (id <= 0
          || !Double.isFinite(lat)
          || !Double.isFinite(lon)
          || lat < 40
          || lat > 85
          || lon < -150
          || lon > -50
          || !data.optString("Brand", "GoodLife").equalsIgnoreCase("GoodLife")
          || title.isEmpty()) throw new IOException("Unrecognized club");
      women = data.optBoolean("ForWomen") && !data.optBoolean("CoEd");
      String tz = data.optString("TzTimeZone", "");
      zone =
          ZoneId.of(tz.contains("/") ? tz : Directory.zone(data.optString("TimeZone"), province));
      String opening = data.optString("OpeningDate", "");
      active =
          data.optBoolean("IsOpen", true)
              && (opening.length() < 10
                  || opening.substring(0, 10).compareTo(LocalDate.now(zone).toString()) <= 0);
      readSchedule(data.optJSONArray("RegularOperatingHours"), true);
      readSchedule(data.optJSONArray("OperatingHours"), false);
      raw =
          new JSONObject()
              .put("ClubNumber", id)
              .put("ClubName", title)
              .put("Address1", street)
              .put("City", city)
              .put("Province", province)
              .put("PostalCode", postal)
              .put("Lat", lat)
              .put("Long", lon)
              .put("ForWomen", women)
              .put("TzTimeZone", zone.getId())
              .put("IsOpen", active)
              .put("RegularOperatingHours", data.optJSONArray("RegularOperatingHours"))
              .put("OperatingHours", data.optJSONArray("OperatingHours"));
    }

    void readSchedule(JSONArray rows, boolean recurring) {
      if (rows == null) return;
      // Some closed days use a year-2000 sentinel. Infer their dates from a
      // neighbouring day, then verify that the reported weekday agrees.
      LocalDate first = null;
      for (int i = 0; i < rows.length(); i++) {
        try {
          LocalDate d =
              LocalDateTime.parse(rows.getJSONObject(i).getString("StartTime")).toLocalDate();
          if (d.getYear() > 2000) {
            first = d.minusDays(i);
            break;
          }
        } catch (JSONException | DateTimeException ignored) {
        }
      }
      for (int i = 0; i < rows.length(); i++) {
        try {
          JSONObject row = rows.getJSONObject(i);
          int day = row.getInt("Day") % 7;
          if (day < 0) continue;
          LocalDateTime from = LocalDateTime.parse(row.getString("StartTime"));
          LocalDateTime to = LocalDateTime.parse(row.getString("EndTime"));
          int open = from.toLocalTime().toSecondOfDay() / 60,
              close = to.toLocalTime().toSecondOfDay() / 60;
          if (from.equals(to) || from.getYear() <= 2000) {
            open = 0;
            close = 0;
          } else if (close == 1439 || (close == 0 && (open > 0 || to.isAfter(from)))) close = 1440;
          Hours h = new Hours(open, close, !recurring && row.optBoolean("IsOverridden"));
          if (recurring) regular[day] = h;
          else if (first != null) {
            LocalDate date = from.getYear() > 2000 ? from.toLocalDate() : first.plusDays(i);
            if (date.getDayOfWeek().getValue() % 7 == day) special.put(date, h);
          }
        } catch (JSONException | DateTimeException ignored) {
        }
      }
    }

    Hours hours(LocalDate d) {
      return special.getOrDefault(d, regular[d.getDayOfWeek().getValue() % 7]);
    }

    boolean isOpen(ZonedDateTime now) {
      Hours today = hours(now.toLocalDate()), previous = hours(now.toLocalDate().minusDays(1));
      int minutes = now.getHour() * 60 + now.getMinute();
      return (today != null && today.open(minutes))
          || (previous != null && previous.end < previous.start && minutes < previous.end);
    }

    String status(ZonedDateTime now) {
      LocalDate date = now.toLocalDate();
      Hours today = hours(date);
      if (today == null) return "Check hours";
      int minute = now.getHour() * 60 + now.getMinute();
      if (isOpen(now)) {
        if (!today.open(minute)) return "Open until " + format(hours(date.minusDays(1)).end);
        if (today.all()) return "Open 24 hours";
        return "Open until " + format(today.end);
      }
      if (!today.closed() && minute < today.start) return "Opens " + format(today.start);
      for (int i = 1; i <= 7; i++) {
        LocalDate next = date.plusDays(i);
        Hours h = hours(next);
        if (h == null) break;
        if (!h.closed())
          return "Closed · Opens "
              + (i == 1 ? "tomorrow" : next.format(DAY))
              + " "
              + format(h.start);
      }
      return "Closed today";
    }

    String name() {
      String label = title;
      if (title.toLowerCase(Locale.CANADA).startsWith(city.toLowerCase(Locale.CANADA) + " "))
        label = title.substring(city.length() + 1);
      if (label.equals("Markham Yonge and Kirk")) label = "Yonge and Kirk";
      return label.replace(" and ", " & ").replace("Hwy Seven", "Hwy 7");
    }

    String address() {
      return street + ", " + city + ", " + province;
    }

    String search() {
      return "GoodLife Fitness, " + address() + " " + postal + ", Canada";
    }
  }

  static String read(InputStream source, int limit) throws IOException {
    try (InputStream input = source;
        ByteArrayOutputStream buf = new ByteArrayOutputStream()) {
      byte[] chunk = new byte[8192];
      int n;
      while ((n = input.read(chunk)) != -1) {
        if (n > limit - buf.size()) throw new IOException("Response too large");
        buf.write(chunk, 0, n);
      }
      return buf.toString(StandardCharsets.UTF_8.name());
    }
  }

  static List<Club> decode(JSONArray data) {
    List<Club> result = new ArrayList<>();
    for (int i = 0; i < data.length(); i++) {
      try {
        result.add(new Club(data.getJSONObject(i)));
      } catch (IOException | JSONException | DateTimeException ignored) {
      }
    }
    return result;
  }

  // GoodLife uses a zero-based month with no padding in its finder URLs.
  static String stamp(LocalDate date) {
    return "" + date.getYear() + (date.getMonthValue() - 1) + date.getDayOfMonth();
  }

  static String rounded(double value) {
    return String.format(Locale.US, "%.2f", value).replace('.', '_');
  }

  static String nearby(double lat, double lon) {
    return BASE
        + FIND
        + rounded(lat)
        + "."
        + rounded(lon)
        + ".undef.undef."
        + stamp(LocalDate.now(ZoneId.of("America/Toronto")))
        + ".json";
  }

  static String exact(Club club) {
    return BASE + DETAILS + club.id + ".false.true." + stamp(LocalDate.now(club.zone)) + ".json";
  }

  static List<Club> fetch(String url) throws IOException, JSONException {
    if (!(url.startsWith(BASE + FIND) || url.startsWith(BASE + DETAILS)))
      throw new IOException("Unexpected endpoint");
    HttpsURLConnection connection = (HttpsURLConnection) new URL(url).openConnection();
    try {
      connection.setRequestProperty("Accept", "application/json");
      connection.setConnectTimeout(8500);
      connection.setReadTimeout(10500);
      connection.setInstanceFollowRedirects(false);
      connection.setUseCaches(false);
      if (connection.getResponseCode() != 200) throw new IOException("Unavailable");
      return decode(
          new JSONObject(read(connection.getInputStream(), 3_000_000))
              .getJSONObject("map")
              .getJSONArray("response"));
    } finally {
      connection.disconnect();
    }
  }
}
