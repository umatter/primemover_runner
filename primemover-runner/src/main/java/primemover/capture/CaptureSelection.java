package primemover.capture;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import primemover.api.model.Configuration;
import primemover.api.model.Preference;
import primemover.model.Crawler;
import primemover.model.IJob;
import primemover.model.jobs.BaseJob;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Which artifacts a job stores. Three levels, the most specific one that is set
 * and readable wins:
 * <ol>
 * <li>the job's {@code capture} behaviour ({@link Source#JOB});</li>
 * <li>the crawler's {@code capture} configuration preference
 * ({@link Source#CRAWLER});</li>
 * <li>the {@link CaptureProfile} ({@link Source#PROFILE}): {@code FULL} stores
 * all five artifacts, {@code COMPACT} all but the HAR.</li>
 * </ol>
 *
 * <p>
 * A value is {@code none}, {@code all}, or a comma-separated list of artifact
 * names ({@code html,screenshot,har,cookies,storage}), in any case.
 *
 * <p>
 * <b>Never store less than was asked.</b> A value that is present but
 * unreadable behaves as if no level had set anything: it does not fall through
 * to a narrower level (a garbled job value ignores the crawler's preference), and
 * it never becomes {@code all}. It gives the profile-level selection and one WARN
 * line. A {@code null} behaviour is different: it is absent, and the crawler
 * level is consulted.
 */
public final class CaptureSelection {

	private static final Logger LOGGER = LoggerFactory.getLogger(CaptureSelection.class);

	public static final String BEHAVIOUR = "capture";
	public static final String PREFERENCE = "capture";

	/** The things a job can store; declaration order is the canonical order. */
	public enum Artifact {
		HTML, SCREENSHOT, HAR, COOKIES, STORAGE;

		public String wireName() {
			return name().toLowerCase(Locale.ROOT);
		}
	}

	/** Which level decided the selection. */
	public enum Source {
		JOB, CRAWLER, PROFILE
	}

	private final EnumSet<Artifact> requested;
	private final Source source;
	private final CaptureProfile profile;

	private CaptureSelection(EnumSet<Artifact> requested, Source source, CaptureProfile profile) {
		this.requested = requested;
		this.source = source;
		this.profile = profile;
	}

	/**
	 * Reads one value. Empty means unreadable; {@code null} (absent) is never
	 * passed in.
	 */
	static Optional<EnumSet<Artifact>> parse(String value) {
		String text = value.strip().toLowerCase(Locale.ROOT);
		if (text.isEmpty()) {
			return Optional.empty();
		}
		if (text.equals("none")) {
			return Optional.of(EnumSet.noneOf(Artifact.class));
		}
		if (text.equals("all")) {
			return Optional.of(EnumSet.allOf(Artifact.class));
		}
		EnumSet<Artifact> artifacts = EnumSet.noneOf(Artifact.class);
		for (String token : text.split(",", -1)) {
			String name = token.strip();
			Artifact match = null;
			for (Artifact artifact : Artifact.values()) {
				if (artifact.wireName().equals(name)) {
					match = artifact;
				}
			}
			if (match == null) {
				return Optional.empty();
			}
			artifacts.add(match);
		}
		return Optional.of(artifacts);
	}

	/** Same as {@link #resolve(String, Configuration, CaptureProfile, Long)}, reading a job and its crawler. */
	public static CaptureSelection resolve(IJob job, @Nullable Crawler crawler, CaptureProfile profile) {
		String behaviour = job instanceof BaseJob ? ((BaseJob) job).getCapture() : null;
		Configuration raw = crawler == null ? null : crawler.getRawConfiguration();
		return resolve(behaviour, raw, profile, job != null ? job.getId() : null);
	}

	public static CaptureSelection resolve(@Nullable String jobBehaviour,
			@Nullable Configuration rawConfiguration, CaptureProfile profile, @Nullable Long jobId) {
		if (jobBehaviour != null) {
			Optional<EnumSet<Artifact>> parsed = parse(jobBehaviour);
			if (parsed.isPresent()) {
				return new CaptureSelection(parsed.get(), Source.JOB, profile);
			}
			LOGGER.warn("job {}: {} '{}' not understood, storing what the capture profile {} stores", jobId,
					BEHAVIOUR, jobBehaviour, profile);
			return ofProfile(profile);
		}

		if (rawConfiguration != null && rawConfiguration.getPreferences() != null) {
			for (Preference preference : rawConfiguration.getPreferences()) {
				if (preference == null || preference.getName() == null
						|| !PREFERENCE.equalsIgnoreCase(preference.getName().strip())
						|| Boolean.FALSE.equals(preference.getActive())) {
					continue;
				}
				String raw = preference.getValue() == null ? "" : preference.getValue();
				String value = raw.strip();
				if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
					value = value.substring(1, value.length() - 1);
				}
				Optional<EnumSet<Artifact>> parsed = parse(value);
				if (parsed.isPresent()) {
					return new CaptureSelection(parsed.get(), Source.CRAWLER, profile);
				}
				LOGGER.warn("configuration {}: {} '{}' not understood, storing what the capture profile {} stores",
						rawConfiguration.getId(), PREFERENCE, raw, profile);
				break;
			}
		}
		return ofProfile(profile);
	}

	private static CaptureSelection ofProfile(CaptureProfile profile) {
		EnumSet<Artifact> artifacts = EnumSet.allOf(Artifact.class);
		if (!profile.recordsHar()) {
			artifacts.remove(Artifact.HAR);
		}
		return new CaptureSelection(artifacts, Source.PROFILE, profile);
	}

	public boolean stores(Artifact artifact) {
		return requested.contains(artifact);
	}

	/** The artifacts stored, in canonical order. */
	public Set<Artifact> requested() {
		return Collections.unmodifiableSet(requested);
	}

	public Source source() {
		return source;
	}

	public CaptureProfile profile() {
		return profile;
	}

	/** Whether the job's data carries a manifest of what was asked: only when a job or crawler asked. */
	public boolean writesManifest() {
		return source != Source.PROFILE;
	}
}
