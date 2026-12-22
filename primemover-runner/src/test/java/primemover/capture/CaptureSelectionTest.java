package primemover.capture;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import primemover.api.model.Configuration;
import primemover.api.model.Preference;
import primemover.capture.CaptureSelection.Artifact;
import primemover.capture.CaptureSelection.Source;
import primemover.model.Crawler;
import primemover.model.jobs.WaitJob;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which artifacts a job stores, from the job's {@code capture} behaviour, the
 * crawler's {@code capture} preference and the {@code capture_profile}. The
 * rule under test is that nothing ever stores less than was asked: a value that
 * is present but unreadable behaves as if no level had set anything.
 */
class CaptureSelectionTest {

	private static Configuration config(Preference... prefs) {
		Configuration config = new Configuration();
		config.setPreferences(new ArrayList<>(List.of(prefs)));
		return config;
	}

	private static Configuration capture(String value) {
		return config(new Preference("capture", value));
	}

	@Test
	@DisplayName("parse: none, all, a list in any case with spaces, duplicates collapsed")
	void parseReadable() {
		assertThat(CaptureSelection.parse("none")).contains(EnumSet.noneOf(Artifact.class));
		assertThat(CaptureSelection.parse("all")).contains(EnumSet.allOf(Artifact.class));
		assertThat(CaptureSelection.parse("html,screenshot"))
				.contains(EnumSet.of(Artifact.HTML, Artifact.SCREENSHOT));
		assertThat(CaptureSelection.parse(" HTML , Screenshot "))
				.contains(EnumSet.of(Artifact.HTML, Artifact.SCREENSHOT));
		assertThat(CaptureSelection.parse("html,html")).contains(EnumSet.of(Artifact.HTML));
	}

	@Test
	@DisplayName("parse: empty, blank, unknown names, none mixed with a name, JSON arrays are unreadable")
	void parseUnreadable() {
		for (String value : new String[] { "", "   ", "html,video", "none,html", "all,html", "html,",
				"[\"html\"]" }) {
			assertThat(CaptureSelection.parse(value)).as(value).isEqualTo(Optional.empty());
		}
	}

	@Test
	@DisplayName("the job's behaviour beats the crawler's preference and the profile")
	void jobLevel() {
		CaptureSelection selection = CaptureSelection.resolve("html", capture("none"), CaptureProfile.FULL,
				7L);
		assertThat(selection.requested()).containsExactly(Artifact.HTML);
		assertThat(selection.source()).isEqualTo(Source.JOB);
		assertThat(selection.writesManifest()).isTrue();
	}

	@Test
	@DisplayName("without a behaviour the crawler's preference decides, JSON-quoted or not")
	void crawlerLevel() {
		CaptureSelection selection = CaptureSelection.resolve(null, capture("screenshot,cookies"),
				CaptureProfile.FULL, 7L);
		assertThat(selection.source()).isEqualTo(Source.CRAWLER);
		assertThat(selection.requested()).containsExactly(Artifact.SCREENSHOT, Artifact.COOKIES);

		CaptureSelection none = CaptureSelection.resolve(null, capture("\"None\""), CaptureProfile.FULL, 7L);
		assertThat(none.source()).isEqualTo(Source.CRAWLER);
		assertThat(none.requested()).isEmpty();
	}

	@Test
	@DisplayName("an inactive preference sets nothing: the profile decides and no manifest is written")
	void inactivePreference() {
		Preference inactive = new Preference("capture", "none");
		inactive.setActive(false);
		CaptureSelection selection = CaptureSelection.resolve(null, config(inactive), CaptureProfile.COMPACT,
				7L);
		assertThat(selection.source()).isEqualTo(Source.PROFILE);
		assertThat(selection.writesManifest()).isFalse();
		assertThat(selection.stores(Artifact.HAR)).isFalse();
		assertThat(selection.requested()).containsExactly(Artifact.HTML, Artifact.SCREENSHOT,
				Artifact.COOKIES, Artifact.STORAGE);
	}

	@Test
	@DisplayName("profile level: FULL stores all five, COMPACT all but the HAR")
	void profileLevel() {
		assertThat(CaptureSelection.resolve(null, null, CaptureProfile.FULL, null).requested())
				.containsExactly(Artifact.values());
		CaptureSelection compact = CaptureSelection.resolve(null, null, CaptureProfile.COMPACT, null);
		assertThat(compact.requested()).doesNotContain(Artifact.HAR).hasSize(4);
		assertThat(compact.profile()).isEqualTo(CaptureProfile.COMPACT);
	}

	@Test
	@DisplayName("an explicit request beats the profile: all or har store the HAR under COMPACT")
	void explicitBeatsProfile() {
		assertThat(CaptureSelection.resolve("all", null, CaptureProfile.COMPACT, 7L).stores(Artifact.HAR))
				.isTrue();
		assertThat(CaptureSelection.resolve("har", null, CaptureProfile.COMPACT, 7L).stores(Artifact.HAR))
				.isTrue();
	}

	@Test
	@DisplayName("an unreadable job value does not fall through to the crawler and never becomes all")
	void unreadableJobValue() {
		CaptureSelection selection = CaptureSelection.resolve("htlm", capture("none"), CaptureProfile.COMPACT,
				7L);
		assertThat(selection.source()).isEqualTo(Source.PROFILE);
		assertThat(selection.requested()).containsExactly(Artifact.HTML, Artifact.SCREENSHOT,
				Artifact.COOKIES, Artifact.STORAGE);
		assertThat(selection.stores(Artifact.HAR)).isFalse();
		assertThat(selection.writesManifest()).isFalse();
	}

	@Test
	@DisplayName("an empty job value (a behaviour row with a null value) does not fall through to the crawler")
	void emptyJobValue() {
		CaptureSelection selection = CaptureSelection.resolve("", capture("none"), CaptureProfile.COMPACT, 7L);
		assertThat(selection.source()).isEqualTo(Source.PROFILE);
		assertThat(selection.stores(Artifact.HTML)).isTrue();
		assertThat(selection.writesManifest()).isFalse();
	}

	@Test
	@DisplayName("a preference's name is matched trimmed and case-insensitively, as the profile lookup does")
	void preferenceNameMatching() {
		CaptureSelection selection = CaptureSelection.resolve(null, config(new Preference(" Capture ", "none")),
				CaptureProfile.FULL, 7L);
		assertThat(selection.source()).isEqualTo(Source.CRAWLER);
		assertThat(selection.requested()).isEmpty();
	}

	@Test
	@DisplayName("an unreadable preference with no behaviour gives the profile level")
	void unreadablePreference() {
		for (String value : new String[] { "htlm", "", "none,html" }) {
			CaptureSelection selection = CaptureSelection.resolve(null, capture(value), CaptureProfile.FULL,
					7L);
			assertThat(selection.source()).as(value).isEqualTo(Source.PROFILE);
			assertThat(selection.requested()).as(value).containsExactly(Artifact.values());
			assertThat(selection.writesManifest()).as(value).isFalse();
		}
	}

	@Test
	@DisplayName("no configuration and no preference list: the profile level, no exception")
	void nothingConfigured() {
		assertThat(CaptureSelection.resolve(null, null, CaptureProfile.FULL, null).source())
				.isEqualTo(Source.PROFILE);
		Configuration noList = new Configuration();
		noList.setPreferences(null);
		assertThat(CaptureSelection.resolve(null, noList, CaptureProfile.FULL, null).source())
				.isEqualTo(Source.PROFILE);
	}

	@Test
	@DisplayName("wire names are the lower-case artifact names")
	void wireNames() {
		assertThat(Artifact.HAR.wireName()).isEqualTo("har");
		assertThat(Artifact.STORAGE.wireName()).isEqualTo("storage");
	}

	@Test
	@DisplayName("resolve(job, crawler): a BaseJob's capture behaviour decides at JOB; a null crawler is fine")
	void resolveFromJobAndCrawler() {
		WaitJob job = new WaitJob();
		job.setCapture("html");

		CaptureSelection selection = CaptureSelection.resolve(job, null, CaptureProfile.FULL);

		assertThat(selection.source()).isEqualTo(Source.JOB);
		assertThat(selection.stores(Artifact.HTML)).isTrue();
		assertThat(selection.stores(Artifact.HAR)).isFalse();
	}

	@Test
	@DisplayName("resolve(job, crawler): a job without the behaviour falls back to the crawler's raw configuration")
	void resolveFromCrawlerFallback() {
		WaitJob job = new WaitJob();
		Crawler crawler = new Crawler();
		crawler.setRawConfiguration(capture("none"));

		CaptureSelection selection = CaptureSelection.resolve(job, crawler, CaptureProfile.FULL);

		assertThat(selection.source()).isEqualTo(Source.CRAWLER);
		assertThat(selection.requested()).isEmpty();
	}
}
