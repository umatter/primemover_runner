package primemover.service.datawriter;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.Cookie;
import primemover.api.model.Configuration;
import primemover.api.model.Preference;
import primemover.capture.CaptureProfile;
import primemover.capture.CaptureSelection;
import primemover.capture.CaptureSelection.Artifact;
import primemover.capture.SessionStorageRef;
import primemover.model.LocationInfo;
import primemover.model.jobs.WaitJob;
import primemover.runner.RecordedJobData;
import primemover.runner.RecordedJobDataBuilder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/** The archive stores only the selected artifacts and says what was asked. */
class JobDataWriterCaptureTest {

	private static final String ID = "717527";
	private static final String LOCATION = "proxy_location_" + ID + ".json";
	private static final String HAR = "trafic_har_" + ID + ".json";
	private static final String PAGE = "page_finalsource_" + ID + ".html";
	private static final String COOKIES = "page_cookies_" + ID + ".json";
	private static final String LOCAL = "page_localstorage_" + ID + ".json";
	private static final String SESSION = "page_sessionstorage_" + ID + ".json";
	private static final String REF = "page_sessionstorage_ref_" + ID + ".json";
	private static final String SHOT = "page_screenshot_" + ID + ".png";
	private static final String MANIFEST = "capture_" + ID + ".json";
	private static final String WARNINGS = "job_warnings_" + ID + ".json";

	private static RecordedJobDataBuilder builder(boolean har, boolean cookies) {
		WaitJob job = new WaitJob();
		job.setId(717527L);
		job.setTask("wait");
		LocationInfo location = new LocationInfo();
		location.setIp("1.2.3.4");
		RecordedJobDataBuilder b = new RecordedJobDataBuilder(job).setPageSource("<html>serp</html>")
				.setScreenshot(new byte[] { 1, 2, 3 }).setLocalStorage("{\"l\":1}")
				.setSessionStorage("{\"s\":1}").setLocation(location);
		if (har) {
			b.setHar("{\"log\":{}}");
		}
		if (cookies) {
			b.setCookies(Set.of(new Cookie("a", "b")));
		}
		return b;
	}

	private static RecordedJobData recording(RecordedJobDataBuilder b, CaptureSelection selection) {
		RecordedJobData data = b.build();
		data.addWarnings(List.of("one warning"));
		data.setCaptureSelection(selection);
		return data;
	}

	/** Entry name without its date prefix (14 characters of digits and an underscore) -> content. */
	private static Map<String, String> entries(RecordedJobData data) throws Exception {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		assertThat(new JobDataWriter(data).writeData(out)).isTrue();
		Map<String, String> entries = new LinkedHashMap<>();
		try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
			ZipEntry entry;
			while ((entry = zip.getNextEntry()) != null) {
				String name = entry.getName();
				entries.put(name.substring(name.indexOf('_') + 1),
						new String(zip.readAllBytes(), StandardCharsets.UTF_8));
			}
		}
		return entries;
	}

	private static Configuration crawler(String value) {
		Configuration config = new Configuration();
		config.setPreferences(new ArrayList<>(List.of(new Preference("capture", value))));
		return config;
	}

	private static CaptureSelection job(String value, CaptureProfile profile) {
		return CaptureSelection.resolve(value, null, profile, 717527L);
	}

	@Test
	@DisplayName("no selection attached: every entry that has data, no manifest")
	void noSelectionIsUnchanged() throws Exception {
		Map<String, String> entries = entries(recording(builder(true, true), null));
		assertThat(entries.keySet()).containsExactly(LOCATION, HAR, PAGE, COOKIES, LOCAL, SESSION, SHOT,
				WARNINGS);
	}

	@Test
	@DisplayName("a profile-level selection changes nothing and writes no manifest")
	void profileLevelWritesNoManifest() throws Exception {
		CaptureSelection selection = CaptureSelection.resolve(null, null, CaptureProfile.FULL, 717527L);
		Map<String, String> entries = entries(recording(builder(true, true), selection));
		assertThat(entries.keySet()).containsExactly(LOCATION, HAR, PAGE, COOKIES, LOCAL, SESSION, SHOT,
				WARNINGS);
	}

	@Test
	@DisplayName("none: location, manifest and warnings only")
	void none() throws Exception {
		Map<String, String> entries = entries(
				recording(builder(true, true), job("none", CaptureProfile.FULL)));
		assertThat(entries.keySet()).containsExactly(LOCATION, MANIFEST, WARNINGS);
		assertThat(new ObjectMapper().readTree(entries.get(MANIFEST))).isEqualTo(new ObjectMapper().readTree(
				"{\"requested\":[],\"unavailable\":[],\"stored\":[],\"source\":\"job\",\"profile\":\"full\"}"));
		assertThat(entries.get(MANIFEST))
				.isEqualTo("{\"requested\":[],\"unavailable\":[],\"stored\":[],\"source\":\"job\",\"profile\":\"full\"}");
	}

	@Test
	@DisplayName("a subset: only those entries, location, manifest, warnings")
	void subset() throws Exception {
		Map<String, String> entries = entries(
				recording(builder(true, true), job("html,screenshot", CaptureProfile.COMPACT)));
		assertThat(entries.keySet()).containsExactly(LOCATION, PAGE, SHOT, MANIFEST, WARNINGS);
		assertThat(entries.get(MANIFEST)).isEqualTo("{\"requested\":[\"html\",\"screenshot\"],\"unavailable\":[],"
				+ "\"stored\":[\"html\",\"screenshot\"],\"source\":\"job\",\"profile\":\"compact\"}");
	}

	@Test
	@DisplayName("requested but not recorded is requested and not stored")
	void requestedButMissing() throws Exception {
		CaptureSelection selection = CaptureSelection.resolve(null, crawler("html,cookies"),
				CaptureProfile.FULL, 717527L);
		Map<String, String> entries = entries(recording(builder(true, false), selection));
		assertThat(entries.get(MANIFEST)).isEqualTo("{\"requested\":[\"html\",\"cookies\"],\"unavailable\":[],"
				+ "\"stored\":[\"html\"],\"source\":\"crawler\",\"profile\":\"full\"}");
	}

	@Test
	@DisplayName("an artifact the runner said it cannot record is listed as unavailable")
	void unavailableHar() throws Exception {
		RecordedJobData data = recording(builder(false, true), job("all", CaptureProfile.FULL));
		data.setCaptureUnavailable(EnumSet.of(Artifact.HAR));
		Map<String, String> entries = entries(data);
		assertThat(entries.get(MANIFEST)).isEqualTo(
				"{\"requested\":[\"html\",\"screenshot\",\"har\",\"cookies\",\"storage\"],\"unavailable\":[\"har\"],"
						+ "\"stored\":[\"html\",\"screenshot\",\"cookies\",\"storage\"],\"source\":\"job\","
						+ "\"profile\":\"full\"}");
	}

	@Test
	@DisplayName("unavailable is cut to what was requested: a HAR nobody asked for is not listed")
	void unavailableIsIntersectedWithRequested() throws Exception {
		RecordedJobData data = recording(builder(false, true), job("html", CaptureProfile.FULL));
		data.setCaptureUnavailable(EnumSet.of(Artifact.HAR));
		assertThat(entries(data).get(MANIFEST)).isEqualTo("{\"requested\":[\"html\"],\"unavailable\":[],"
				+ "\"stored\":[\"html\"],\"source\":\"job\",\"profile\":\"full\"}");
	}

	@Test
	@DisplayName("a profile-level compact selection with a pointer and a jpg writes today's entries, no manifest")
	void compactProfileLevelIsUnchanged() throws Exception {
		SessionStorageRef ref = new SessionStorageRef(717526L, "static-jobdata-visitjob-NULL-717526",
				"ab".repeat(32));
		byte[] jpg = { (byte) 0xFF, (byte) 0xD8, 1, 2, 3 };
		CaptureSelection profileLevel = CaptureSelection.resolve(null, null, CaptureProfile.COMPACT, 717527L);

		Map<String, String> with = entries(recording(
				builder(false, false).setSessionStorageRef(ref).setScreenshot(jpg, "jpg"), profileLevel));
		Map<String, String> today = entries(recording(
				builder(false, false).setSessionStorageRef(ref).setScreenshot(jpg, "jpg"), null));

		assertThat(with.keySet()).containsExactlyElementsOf(today.keySet());
		assertThat(with).doesNotContainKey(MANIFEST).containsKey(REF).containsKey("page_screenshot_" + ID + ".jpg");
		assertThat(with).isEqualTo(today);
	}

	@Test
	@DisplayName("a session storage pointer counts as storage stored")
	void storagePointerCountsAsStored() throws Exception {
		SessionStorageRef ref = new SessionStorageRef(717526L, "static-jobdata-visitjob-NULL-717526",
				"ab".repeat(32));
		Map<String, String> entries = entries(
				recording(builder(false, false).setSessionStorageRef(ref), job("storage", CaptureProfile.FULL)));
		assertThat(entries).containsKey(REF);
		assertThat(entries.get(MANIFEST)).contains("\"stored\":[\"storage\"]");
	}

	@Test
	@DisplayName("without storage selected the pointer is dropped too")
	void storageNotSelectedDropsPointerToo() throws Exception {
		SessionStorageRef ref = new SessionStorageRef(717526L, "static-jobdata-visitjob-NULL-717526",
				"ab".repeat(32));
		Map<String, String> entries = entries(
				recording(builder(false, false).setSessionStorageRef(ref), job("html", CaptureProfile.FULL)));
		assertThat(entries.keySet()).containsExactly(LOCATION, PAGE, MANIFEST, WARNINGS);
	}
}
