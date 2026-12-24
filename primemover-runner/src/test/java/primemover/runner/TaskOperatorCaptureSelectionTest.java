package primemover.runner;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import primemover.capture.CaptureProfile;
import primemover.capture.CaptureSelection;
import primemover.capture.CaptureSelection.Artifact;
import primemover.capture.SessionStorageDeduplicator;
import primemover.capture.SessionStorageRef;
import primemover.model.jobs.WaitJob;
import primemover.runner.context.IJobDataRecorder;
import primemover.service.datawriter.JobDataWriter;
import primemover.service.datawriter.PageSourceWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** How TaskOperator applies a job's capture selection: HAR start, writers, session-storage dedup. */
class TaskOperatorCaptureSelectionTest {

	private static CaptureSelection sel(String jobBehaviour, CaptureProfile profile) {
		return CaptureSelection.resolve(jobBehaviour, null, profile, null);
	}

	private static WaitJob job(long id) {
		WaitJob job = new WaitJob();
		job.setId(id);
		return job;
	}

	@Test
	@DisplayName("HAR starts only when the selection stores it and the runner records it")
	void harDecisionTable() {
		assertThat(TaskOperator.recordsHar(sel(null, CaptureProfile.FULL), true)).isTrue();
		assertThat(TaskOperator.recordsHar(sel(null, CaptureProfile.COMPACT), true)).isFalse();
		assertThat(TaskOperator.recordsHar(sel("har", CaptureProfile.COMPACT), true)).isTrue();
		assertThat(TaskOperator.recordsHar(sel("html", CaptureProfile.FULL), true)).isFalse();
		assertThat(TaskOperator.recordsHar(sel("all", CaptureProfile.FULL), false)).isFalse();
	}

	@Test
	@DisplayName("unavailable: the HAR that was wanted and the runner does not record")
	void unavailableIsTheWantedHarTheRunnerDoesNotRecord() {
		assertThat(TaskOperator.unavailable(sel("all", CaptureProfile.FULL), false)).containsExactly(Artifact.HAR);
		assertThat(TaskOperator.unavailable(sel("html", CaptureProfile.FULL), false)).isEmpty();
		assertThat(TaskOperator.unavailable(sel("all", CaptureProfile.FULL), true)).isEmpty();
	}

	@Test
	@DisplayName("the HAR-unavailable warning: only when the selection stores HAR, was set, and the box is the cause")
	void warnsHarUnavailable() {
		assertThat(TaskOperator.warnsHarUnavailable(sel(null, CaptureProfile.FULL), false, true)).isFalse();
		assertThat(TaskOperator.warnsHarUnavailable(sel("har", CaptureProfile.FULL), false, true)).isTrue();
		assertThat(TaskOperator.warnsHarUnavailable(sel("har", CaptureProfile.FULL), true, false)).isTrue();
		assertThat(TaskOperator.warnsHarUnavailable(sel("html", CaptureProfile.FULL), false, true)).isFalse();
		assertThat(TaskOperator.warnsHarUnavailable(sel("har", CaptureProfile.FULL), true, true)).isFalse();
	}

	@Test
	@DisplayName("attachSelection: the unavailable set only for a selection that writes a manifest")
	void attachSelection() {
		RecordedJobData profileLevel = new RecordedJobDataBuilder(job(1L)).build();
		TaskOperator.attachSelection(profileLevel, sel(null, CaptureProfile.FULL), false);
		assertThat(profileLevel.getCaptureUnavailable()).isEmpty();

		RecordedJobData har = new RecordedJobDataBuilder(job(2L)).build();
		CaptureSelection harSelection = sel("har", CaptureProfile.FULL);
		TaskOperator.attachSelection(har, harSelection, false);
		assertThat(har.getCaptureSelection()).isSameAs(harSelection);
		assertThat(har.getCaptureUnavailable()).containsExactly(Artifact.HAR);

		RecordedJobData html = new RecordedJobDataBuilder(job(3L)).build();
		TaskOperator.attachSelection(html, sel("html", CaptureProfile.FULL), false);
		assertThat(html.getCaptureUnavailable()).isEmpty();

		// an excluded job type: both switches on, the runner still records nothing for it
		RecordedJobData excluded = new RecordedJobDataBuilder(job(4L)).build();
		TaskOperator.attachSelection(excluded, sel("all", CaptureProfile.FULL), false);
		assertThat(excluded.getCaptureUnavailable()).containsExactly(Artifact.HAR);
		assertThat(TaskOperator.warnsHarUnavailable(sel("all", CaptureProfile.FULL), true, true)).isFalse();
	}

	@Test
	@DisplayName("writers: the separate page-source object needs HTML selected and a profile that writes it")
	void writers() {
		RecordedJobData data = new RecordedJobDataBuilder(job(1L)).setPageSource("<html/>").build();
		PageSourceWriter page = new PageSourceWriter(data);

		assertThat(TaskOperator.keepsWriter(sel(null, CaptureProfile.FULL), page)).isTrue();
		assertThat(TaskOperator.keepsWriter(sel(null, CaptureProfile.COMPACT), page)).isFalse();
		assertThat(TaskOperator.keepsWriter(sel("html", CaptureProfile.FULL), page)).isTrue();
		assertThat(TaskOperator.keepsWriter(sel("screenshot", CaptureProfile.FULL), page)).isFalse();
		assertThat(TaskOperator.keepsWriter(sel("html", CaptureProfile.COMPACT), page)).isFalse();

		JobDataWriter zip = new JobDataWriter(data);
		for (CaptureProfile profile : CaptureProfile.values()) {
			assertThat(TaskOperator.keepsWriter(sel("none", profile), zip)).isTrue();
		}
	}

	@Test
	@DisplayName("a job that does not store STORAGE takes no part in the dedup")
	void storageNotSelectedSkipsDedup() {
		String storage = "{\"SerpCache\":\"blob\"}";
		SessionStorageDeduplicator dedup = new SessionStorageDeduplicator();
		CaptureSelection html = sel("html", CaptureProfile.COMPACT);

		IJobDataRecorder first = mock(IJobDataRecorder.class);
		TaskOperator.recordSessionStorage(first, job(1L), storage, html, dedup);
		dedup.written(1L, true);
		IJobDataRecorder second = mock(IJobDataRecorder.class);
		TaskOperator.recordSessionStorage(second, job(2L), storage, html, dedup);
		dedup.written(2L, true);

		verify(first).setSessionStorage(storage);
		verify(second).setSessionStorage(storage);
		verify(first, never()).setSessionStorageRef(any());
		verify(second, never()).setSessionStorageRef(any());

		IJobDataRecorder third = mock(IJobDataRecorder.class);
		TaskOperator.recordSessionStorage(third, job(3L), storage, sel("storage", CaptureProfile.COMPACT), dedup);
		verify(third).setSessionStorage(storage);
		verify(third, never()).setSessionStorageRef(any());
	}

	@Test
	@DisplayName("a job that stores STORAGE dedupes as before")
	void storageSelectedDedupesAsBefore() {
		String storage = "{\"SerpCache\":\"blob\"}";
		SessionStorageDeduplicator dedup = new SessionStorageDeduplicator();
		CaptureSelection selection = sel("storage", CaptureProfile.COMPACT);

		IJobDataRecorder first = mock(IJobDataRecorder.class);
		TaskOperator.recordSessionStorage(first, job(1L), storage, selection, dedup);
		verify(first, never()).setSessionStorageRef(any());
		dedup.written(1L, true);

		IJobDataRecorder second = mock(IJobDataRecorder.class);
		TaskOperator.recordSessionStorage(second, job(2L), storage, selection, dedup);
		ArgumentCaptor<SessionStorageRef> ref = ArgumentCaptor.forClass(SessionStorageRef.class);
		verify(second).setSessionStorageRef(ref.capture());
		assertThat(ref.getValue().getJobId()).isEqualTo(1L);
	}

	@Test
	@DisplayName("written() for a job that never checked does not make it a pointer target")
	void writtenForAJobThatNeverCheckedIsHarmless() {
		String storage = "{\"SerpCache\":\"blob\"}";
		SessionStorageDeduplicator dedup = new SessionStorageDeduplicator();
		dedup.written(1L, true);

		IJobDataRecorder recorder = mock(IJobDataRecorder.class);
		TaskOperator.recordSessionStorage(recorder, job(2L), storage, sel("storage", CaptureProfile.COMPACT), dedup);
		verify(recorder, never()).setSessionStorageRef(any());
	}
}
