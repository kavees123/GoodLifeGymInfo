package ca.clubcheck.finder;

import static org.junit.Assert.*;

import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.json.*;
import org.junit.Test;

public class DirectoryTest {
  @Test
  public void bundledRowsContainOnlyClubs() throws Exception {
    JSONArray data =
        new JSONArray(
            Directory.read(
                Files.newInputStream(Paths.get("src/main/assets/directory.json")), 3_000_000));
    List<Directory.Club> clubs = Directory.decode(data);
    assertEquals(data.length(), clubs.size());
    assertEquals(191, clubs.size());
    Set<Integer> ids = new HashSet<>();
    for (Directory.Club club : clubs) {
      assertTrue(ids.add(club.id));
      assertTrue(club.lat >= 40 && club.lat <= 85);
      assertTrue(club.lon >= -150 && club.lon <= -50);
      assertFalse(club.name().isEmpty());
      assertTrue(club.search().endsWith(", Canada"));
      Directory.Club cached = new Directory.Club(club.raw);
      assertEquals(club.id, cached.id);
      assertEquals(club.women, cached.women);
      assertEquals(club.zone, cached.zone);
    }
  }

  @Test
  public void distancesAndCoordinatesAreValidated() throws Exception {
    assertEquals(0, Directory.distance(0, 0, 0, 0), 0);
    assertEquals(111.195, Directory.distance(0, 0, 1, 0), 0.005);
    assertFalse(new Locations.Spot("Test", Double.NaN, 0).valid());
    assertFalse(new Locations.Spot("Test", 0, 181).valid());
    assertFalse(new Locations.Spot("", 0, 0).valid());
    Locations.Spot original = new Locations.Spot("Sample", 0, 0);
    assertEquals(original.name, new Locations.Spot(original.data()).name);
  }

  @Test
  public void nearbyRequestRoundsCoordinatesAndEncodesMonth() {
    assertEquals("50_13", Directory.rounded(50.126));
    assertEquals("-100_98", Directory.rounded(-100.981));
    assertEquals("202601", Directory.stamp(LocalDate.of(2026, 1, 1)));
    assertTrue(Directory.nearby(50.126, -100.981).contains(".50_13.-100_98.undef.undef."));
  }

  @Test
  public void regularHoursAndOvernightBoundaries() {
    Directory.Hours day = new Directory.Hours(9 * 60, 17 * 60, false);
    assertFalse(day.open(539));
    assertTrue(day.open(540));
    assertTrue(day.open(1019));
    assertFalse(day.open(1020));
    assertEquals("9 AM – 5 PM", day.text());
    assertEquals("Open 24 hours", new Directory.Hours(0, 1440, false).text());
    assertEquals("Closed", new Directory.Hours(0, 0, true).text());
    assertTrue(new Directory.Hours(20 * 60, 120, false).open(23 * 60));
  }

  @Test
  public void sentinelClosureAndOvernightCarry() throws Exception {
    JSONObject gym =
        new JSONObject()
            .put("ClubNumber", 1)
            .put("ClubName", "Sample")
            .put("City", "Sample")
            .put("Province", "ON")
            .put("Address1", "Example")
            .put("Lat", 50)
            .put("Long", -100);
    JSONArray hours =
        new JSONArray()
            .put(
                new JSONObject()
                    .put("Day", 4)
                    .put("StartTime", "2026-12-24T22:00:00")
                    .put("EndTime", "2026-12-25T02:00:00"))
            .put(
                new JSONObject()
                    .put("Day", 5)
                    .put("StartTime", "2000-01-01T00:00:00")
                    .put("EndTime", "2000-01-01T00:00:00")
                    .put("IsOverridden", true));
    Directory.Club club = new Directory.Club(gym.put("OperatingHours", hours));
    LocalDate friday = LocalDate.of(2026, 12, 25);
    assertTrue(club.hours(friday).closed());
    assertTrue(club.hours(friday).special);
    assertTrue(club.isOpen(friday.atTime(1, 59).atZone(club.zone)));
    assertFalse(club.isOpen(friday.atTime(2, 0).atZone(club.zone)));
  }

  @Test
  public void rejectOversizedResponse() {
    assertThrows(
        IOException.class, () -> Directory.read(new ByteArrayInputStream(new byte[12]), 10));
  }

  @Test
  public void validateChartBounds() {
    String valid = "chart:180:320:1280:795:340:900";
    assertEquals(360, GooglePanel.displayHeight(valid, 640, 900));
    assertEquals(1f, GooglePanel.pageScale(valid, 640, 2560), 0.001);
    assertEquals(0, GooglePanel.displayHeight(valid, 640, 100));
    for (String invalid :
        new String[] {
          null,
          "duration",
          "restricted",
          "chart:100:220:400:-1:10:900",
          "chart:180:320:1280:999:350:900",
          "chart:180:320:1280:400:850:900",
          "chart:250:500:150:0:0:200"
        }) {
      assertNull(GooglePanel.sizes(invalid));
    }
  }
}
