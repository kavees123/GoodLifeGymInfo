package ca.clubcheck.finder;

import android.content.SharedPreferences;
import java.util.*;
import org.json.*;

/** User-selected places live only in this installation's private preferences. */
final class Locations {
  final List<Spot> entries = new ArrayList<>();
  String home;
  private final SharedPreferences prefs;

  static final class Spot {
    final String id, name, address;
    final double lat, lon;

    Spot(String id, String name, String address, double lat, double lon) {
      this.id = id;
      this.name = name;
      this.address = address;
      this.lat = lat;
      this.lon = lon;
    }

    Spot(String address, double lat, double lon) {
      this("", address, address, lat, lon);
    }

    Spot(JSONObject data) throws JSONException {
      this(
          data.getString("id"),
          data.getString("name"),
          data.getString("address"),
          data.getDouble("lat"),
          data.getDouble("lon"));
    }

    JSONObject data() throws JSONException {
      return new JSONObject()
          .put("id", id)
          .put("name", name)
          .put("address", address)
          .put("lat", lat)
          .put("lon", lon);
    }

    boolean valid() {
      return Double.isFinite(lat)
          && Double.isFinite(lon)
          && Math.abs(lat) <= 90
          && Math.abs(lon) <= 180
          && !name.trim().isEmpty();
    }

    double distance(Directory.Club club) {
      return Directory.distance(lat, lon, club.lat, club.lon);
    }
  }

  Locations(SharedPreferences prefs) {
    this.prefs = prefs;
    home = prefs.getString("default", "");
    try {
      JSONArray rows = new JSONArray(prefs.getString("locations", "[]"));
      for (int i = 0; i < rows.length(); i++) {
        try {
          Spot spot = new Spot(rows.getJSONObject(i));
          if (spot.valid() && !spot.id.isEmpty()) entries.add(spot);
        } catch (JSONException ignored) {
        }
      }
    } catch (JSONException ignored) {
    }
    if (find(home) == null) home = "";
  }

  Spot find(String id) {
    for (Spot row : entries) if (row.id.equals(id)) return row;
    return null;
  }

  Spot same(Spot spot) {
    if (spot == null) return null;
    for (Spot row : entries)
      if (row.id.equals(spot.id)
          || Directory.distance(row.lat, row.lon, spot.lat, spot.lon) < 0.004) return row;
    return null;
  }

  Spot save(String id, String label, Spot draft, boolean makeDefault) {
    Spot previous = find(id);
    if (previous == null) id = UUID.randomUUID().toString();
    Spot updated = new Spot(id, label.trim(), draft.address, draft.lat, draft.lon);
    if (!updated.valid()) throw new IllegalArgumentException("Invalid saved location");
    if (previous == null) entries.add(updated);
    else entries.set(entries.indexOf(previous), updated);
    if (makeDefault) home = updated.id;
    else if (home.equals(updated.id)) home = "";
    write();
    return updated;
  }

  void delete(Spot spot) {
    entries.remove(spot);
    if (home.equals(spot.id)) home = "";
    write();
  }

  void chooseDefault(Spot spot) {
    home = spot.id.equals(home) ? "" : spot.id;
    write();
  }

  private void write() {
    JSONArray rows = new JSONArray();
    try {
      for (Spot spot : entries) rows.put(spot.data());
      prefs.edit().putString("locations", rows.toString()).putString("default", home).apply();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }
}
