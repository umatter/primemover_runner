package primemover.api.converter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import primemover.anticaptcha.CaptchaSolvingType;
import primemover.api.model.Behaviour;
import primemover.api.model.Job;
import primemover.model.IJob;
import primemover.model.jobs.BaseJob;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every job the converter builds carries the {@code capture} behaviour.
 *
 * <p>
 * {@code clearstoragejob} and {@code assertproxyjob} / {@code assertproxybyoxylabsjob} are the
 * two that bypass {@code setBaseFields}: they are built by constructors. If the field is not
 * set on those paths, an experiment-wide "store nothing" default would silently store
 * everything for those jobs.
 */
class PrimemoverApiConverterCaptureTest {

	/**
	 * Every type string the dispatch in {@code PrimemoverApiConverter.convertApiJob} accepts,
	 * with the behaviours that type needs to convert. This list must match that switch: add a
	 * case there, add it here.
	 */
	private static Stream<Object[]> jobTypes() {
		Map<String, Map<String, String>> types = new LinkedHashMap<>();
		Map<String, String> selector = Map.of("selectionType", "XPATH", "selector", "//a");
		types.put("visitjob", Map.of("url", "https://example.com"));
		types.put("waitjob", Map.of());
		types.put("tryentertextfieldjob", Map.of("selectionType", "XPATH", "selector", "//input", "text", "x"));
		types.put("entertextfieldjob", Map.of("selectionType", "XPATH", "selector", "//input", "text", "x"));
		types.put("singleselecturljob", Map.of("decisionType", "FIRST", "selectionType", "XPATH", "selector", "//a"));
		types.put("singleselectjob", Map.of("decisionType", "FIRST", "selectionType", "XPATH", "selector", "//a"));
		types.put("tryswitchjob", selector);
		types.put("switchjob", selector);
		types.put("tryclickjob", selector);
		types.put("clickjob", selector);
		types.put("scrollbydurationjob", Map.of("duration", "5", "scrollDirection", "DOWN"));
		types.put("tryscrollbydurationjob", Map.of("duration", "5", "scrollDirection", "DOWN"));
		types.put("scrollbylengthjob", Map.of("length", "100", "scrollDirection", "DOWN"));
		types.put("tryscrollbylengthjob", Map.of("length", "100", "scrollDirection", "DOWN"));
		types.put("handlealertjob", Map.of());
		types.put("tryhandlealertjob", Map.of());
		types.put("lambdasingleselectjob", Map.of("linkValue", "fn"));
		types.put("lambdaselectjob", Map.of("linkValue", "fn"));
		types.put("clearstoragejob", Map.of("scope", "none"));
		types.put("assertproxyjob", Map.of("country", "CH"));
		types.put("assertproxybyoxylabsjob", Map.of("country", "CH"));
		return types.entrySet().stream().map(e -> new Object[] { e.getKey(), e.getValue() });
	}

	private static IJob convert(String type, Map<String, String> needed, String capture) throws Exception {
		List<Behaviour> behaviours = new ArrayList<>();
		needed.forEach((k, v) -> behaviours.add(behaviour(k, v)));
		if (capture != null) {
			behaviours.add(behaviour("capture", capture));
		}
		Job job = new Job();
		job.setId(7L);
		job.setName("n");
		job.setDescription("d");
		job.setType(type);
		job.setBehaviors(behaviours);

		Method convert = PrimemoverApiConverter.class.getDeclaredMethod("convertApiJob", Job.class,
				CaptchaSolvingType.class);
		convert.setAccessible(true);
		try {
			return (IJob) convert.invoke(null, job, CaptchaSolvingType.NEVER);
		} catch (InvocationTargetException e) {
			throw (Exception) e.getCause();
		}
	}

	private static IJob convertRows(List<Behaviour> rows) throws Exception {
		Job job = new Job();
		job.setId(7L);
		job.setName("n");
		job.setDescription("d");
		job.setType("waitjob");
		job.setBehaviors(rows);
		Method convert = PrimemoverApiConverter.class.getDeclaredMethod("convertApiJob", Job.class,
				CaptchaSolvingType.class);
		convert.setAccessible(true);
		return (IJob) convert.invoke(null, job, CaptchaSolvingType.NEVER);
	}

	private static Behaviour inactive(String name, String value) {
		Behaviour b = behaviour(name, value);
		b.setActive(false);
		return b;
	}

	private static Behaviour behaviour(String name, String value) {
		Behaviour b = new Behaviour();
		b.setName(name);
		b.setValue(value);
		return b;
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("jobTypes")
	@DisplayName("every job type carries its capture behaviour")
	void everyJobTypeCarriesCapture(String type, Map<String, String> needed) throws Exception {
		IJob job = convert(type, needed, "html,cookies");

		assertThat(job).isInstanceOf(BaseJob.class);
		assertThat(((BaseJob) job).getCapture()).isEqualTo("html,cookies");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("jobTypes")
	@DisplayName("a capture row with a null value is the empty string (unreadable), never absent")
	void nullValuedRowIsEmptyString(String type, Map<String, String> needed) throws Exception {
		List<Behaviour> rows = new ArrayList<>();
		needed.forEach((k, v) -> rows.add(behaviour(k, v)));
		rows.add(behaviour("capture", null));
		Job job = new Job();
		job.setId(7L);
		job.setName("n");
		job.setDescription("d");
		job.setType(type);
		job.setBehaviors(rows);
		Method convert = PrimemoverApiConverter.class.getDeclaredMethod("convertApiJob", Job.class,
				CaptchaSolvingType.class);
		convert.setAccessible(true);
		IJob converted = (IJob) convert.invoke(null, job, CaptchaSolvingType.NEVER);

		assertThat(((BaseJob) converted).getCapture()).isEqualTo("");
	}

	@Test
	@DisplayName("an inactive capture row is absent")
	void inactiveRowIsAbsent() throws Exception {
		IJob job = convertRows(List.of(inactive("capture", "none")));
		assertThat(((BaseJob) job).getCapture()).isNull();
	}

	@Test
	@DisplayName("the first active capture row decides; a row with a null active still applies")
	void firstActiveRowDecides() throws Exception {
		IJob job = convertRows(List.of(inactive("capture", "none"), behaviour("capture", "html"),
				behaviour("capture", "all")));
		assertThat(((BaseJob) job).getCapture()).isEqualTo("html");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("jobTypes")
	@DisplayName("an absent capture behaviour is null, not an empty string")
	void absentBehaviourIsNull(String type, Map<String, String> needed) throws Exception {
		IJob job = convert(type, needed, null);

		assertThat(job).isInstanceOf(BaseJob.class);
		assertThat(((BaseJob) job).getCapture()).isNull();
	}
}
