package primemover.service.datawriter;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.openqa.selenium.Cookie;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import primemover.capture.CaptureSelection;
import primemover.capture.CaptureSelection.Artifact;
import primemover.runner.RecordedJobData;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Date;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class JobDataWriter extends RecordedJobDataBaseWriter<RecordedJobData> {

	private final static Logger logger = LoggerFactory.getLogger(JobDataWriter.class);

	public JobDataWriter(RecordedJobData data) {
		super(data, "static-jobdata", "zip", "application/zip", "job data stored as zip");
	}

	private static void writeCookies(OutputStream os, RecordedJobData data) throws IOException {
		logger.debug("writting cookies");

		Integer cnt = 0;

		StringBuilder tmp = new StringBuilder(1024);
		tmp.append("[");
		for (Cookie item : data.getCookies()) {

			if (cnt > 0) {
				tmp.append(",");
			}

			tmp.append("{");

			tmp.append("domain: '");
			tmp.append(item.getDomain());
			tmp.append("',");

			tmp.append("name: '");
			tmp.append(item.getName());
			tmp.append("',");

			tmp.append("path: '");
			tmp.append(item.getPath());
			tmp.append("',");

			tmp.append("value: '");
			tmp.append(item.getValue());
			tmp.append("',");

			tmp.append("expiry: '");
			tmp.append(item.getExpiry());
			tmp.append("'");

			tmp.append("}");

			cnt++;
		}
		tmp.append("]");

		os.write(tmp.toString().getBytes(StandardCharsets.UTF_8));
	}

	private static boolean wants(CaptureSelection selection, Artifact artifact) {
		return selection == null || selection.stores(artifact);
	}

	private static Map<String, Object> manifestOf(RecordedJobData data, CaptureSelection selection,
			Set<Artifact> stored) {
		Set<Artifact> unavailable = EnumSet.noneOf(Artifact.class);
		unavailable.addAll(data.getCaptureUnavailable());
		unavailable.retainAll(selection.requested());

		Map<String, Object> manifest = new LinkedHashMap<>();
		manifest.put("requested", names(selection.requested()));
		manifest.put("unavailable", names(unavailable));
		manifest.put("stored", names(stored));
		manifest.put("source", selection.source().name().toLowerCase(Locale.ROOT));
		manifest.put("profile", selection.profile().name().toLowerCase(Locale.ROOT));
		return manifest;
	}

	/** Lower-case names in canonical (declaration) order. */
	private static List<String> names(Set<Artifact> artifacts) {
		return Arrays.stream(Artifact.values()).filter(artifacts::contains).map(Artifact::wireName)
				.toList();
	}

	@Override
	public boolean writeData(OutputStream os) {
		RecordedJobData data = getData();
		logger.info("writting jobdata as Zip for job {}", data.getJob().getId());

		// json mapper
		ObjectMapper mapper = new ObjectMapper();

		// create filename
		String datePrefix = StorageUtility.formatDateForFilePrefix(new Date());
		String jobId = data.getJob().getId().toString();

		// prepare streams
		try (ZipOutputStream zipOut = new ZipOutputStream(os)) {

			// entries
			String locationData = datePrefix + "_proxy_location_" + jobId + ".json";
			String traficData = datePrefix + "_trafic_har_" + jobId + ".json";
			String pageSourceData = datePrefix + "_page_finalsource_" + jobId + ".html";
			String cookies = datePrefix + "_page_cookies_" + jobId + ".json";
			String localStorage = datePrefix + "_page_localstorage_" + jobId + ".json";
			String sessionStorage = datePrefix + "_page_sessionstorage_" + jobId + ".json";
			String sessionStorageRef = datePrefix + "_page_sessionstorage_ref_" + jobId + ".json";
			String screenshot = datePrefix + "_page_screenshot_" + jobId + "." + data.getScreenshotExtension();
			String warnings = datePrefix + "_job_warnings_" + jobId + ".json";

			String manifest = datePrefix + "_capture_" + jobId + ".json";

			ZipEntry zipEntry;

			// which browser artifacts this job stores; no selection means all of them
			CaptureSelection selection = data.getCaptureSelection();
			Set<Artifact> stored = EnumSet.noneOf(Artifact.class);

			// location data
			if (data.hasLocationInfo()) {
				zipEntry = new ZipEntry(locationData);
				zipOut.putNextEntry(zipEntry);
				String json = mapper.writeValueAsString(data.getLocation());
				byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
				zipOut.write(bytes);
			}

			// trafic data
			if (data.hasHar() && wants(selection, Artifact.HAR)) {
				stored.add(Artifact.HAR);
				zipEntry = new ZipEntry(traficData);
				zipOut.putNextEntry(zipEntry);
				byte[] tmpByte = data.getHar().getBytes(StandardCharsets.UTF_8);
				zipOut.write(tmpByte);
			}

			// Page Source
			if (data.hasPageSource() && wants(selection, Artifact.HTML)) {
				stored.add(Artifact.HTML);
				zipEntry = new ZipEntry(pageSourceData);
				zipOut.putNextEntry(zipEntry);
				byte[] tmpByte = data.getPageSource().getBytes(StandardCharsets.UTF_8);
				zipOut.write(tmpByte);
			}

			// Cookies
			if (data.hasCookies() && wants(selection, Artifact.COOKIES)) {
				stored.add(Artifact.COOKIES);
				zipEntry = new ZipEntry(cookies);
				zipOut.putNextEntry(zipEntry);
				writeCookies(zipOut, data);
			}

			// local Storage
			if (data.hasLocalStorage() && wants(selection, Artifact.STORAGE)) {
				stored.add(Artifact.STORAGE);
				zipEntry = new ZipEntry(localStorage);
				zipOut.putNextEntry(zipEntry);
				byte[] tmpByte = data.getLocalStorage().getBytes(StandardCharsets.UTF_8);
				zipOut.write(tmpByte);
			}

			// session storage: a compact capture stores an unchanged one as a pointer
			// to the earlier job of this session that holds it in full
			if (!wants(selection, Artifact.STORAGE)) {
				// storage not selected: neither the content nor its pointer
			} else if (data.hasSessionStorageRef()) {
				stored.add(Artifact.STORAGE);
				zipEntry = new ZipEntry(sessionStorageRef);
				zipOut.putNextEntry(zipEntry);
				zipOut.write(data.getSessionStorageRef().toJson().getBytes(StandardCharsets.UTF_8));
			} else if (data.hasSessionStorage()) {
				stored.add(Artifact.STORAGE);
				zipEntry = new ZipEntry(sessionStorage);
				zipOut.putNextEntry(zipEntry);
				byte[] tmpByte = data.getSessionStorage().getBytes(StandardCharsets.UTF_8);
				zipOut.write(tmpByte);
			}

			// screenshot
			if (data.hasScreenshot() && wants(selection, Artifact.SCREENSHOT)) {
				stored.add(Artifact.SCREENSHOT);
				zipEntry = new ZipEntry(screenshot);
				zipOut.putNextEntry(zipEntry);
				zipOut.write(data.getScreenshot());
			}

			if (selection != null && selection.writesManifest()) {
				zipEntry = new ZipEntry(manifest);
				zipOut.putNextEntry(zipEntry);
				zipOut.write(mapper.writeValueAsString(manifestOf(data, selection, stored))
						.getBytes(StandardCharsets.UTF_8));
			}

			// Job warnings: why this job is reported as `warning` rather than
			// `success` -- most importantly a lost treatment, which makes the very
			// recordings in this archive control-arm data. The status_message in the
			// database is truncated and eventually rotated away; this archive is the
			// experiment's evidence trail, and a reading of it that cannot tell a
			// degraded session from a clean one is exactly the confusion the whole
			// status contract exists to remove. Written only when there are any, so
			// an unaffected job's archive is byte-for-byte what it always was.
			if (data.hasWarnings()) {
				zipEntry = new ZipEntry(warnings);
				zipOut.putNextEntry(zipEntry);
				byte[] tmpByte = mapper.writeValueAsString(data.getWarnings())
						.getBytes(StandardCharsets.UTF_8);
				zipOut.write(tmpByte);
			}

			// make sure everything is written
			zipOut.finish();
			zipOut.flush();

			logger.debug("Done writing jobdata for job {}", data.getJob().getId());
			return true;
		} catch (IOException e) {
			logger.warn("Error creating jobdata for job {}", data.getJob().getId(), e);
			return false;
		}
	}

	@Override
	public boolean hasOutput() {
		return true;
	}

}
