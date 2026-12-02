/*
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 *
 * Copyright 2019-2022 the original author or authors.
 */
package org.quickperf.jvm.jmcrule;

import org.junit.Test;
import org.openjdk.jmc.common.IDisplayable;
import org.openjdk.jmc.common.item.IItemCollection;
import org.openjdk.jmc.common.unit.IQuantity;
import org.openjdk.jmc.common.unit.UnitLookup;
import org.openjdk.jmc.common.util.IPreferenceValueProvider;
import org.openjdk.jmc.common.util.MethodToolkit;
import org.openjdk.jmc.common.util.TypedPreference;
import org.openjdk.jmc.flightrecorder.rules.*;
import org.openjdk.jmc.flightrecorder.rules.jdk.general.FlightRecordingSupportRule;
import org.openjdk.jmc.flightrecorder.rules.jdk.general.JfrPeriodicEventsFixRule;
import org.openjdk.jmc.flightrecorder.rules.jdk.general.PasswordsInArgumentsRule;
import org.openjdk.jmc.flightrecorder.rules.jdk.general.PasswordsInEnvironmentRule;
import org.openjdk.jmc.flightrecorder.rules.jdk.general.PasswordsInSystemPropertiesRule;
import org.openjdk.jmc.flightrecorder.rules.jdk.general.StackDepthSettingRule;
import org.openjdk.jmc.flightrecorder.rules.jdk.memory.AutoBoxingRule;
import org.openjdk.jmc.flightrecorder.rules.jdk.memory.FullGcRule;
import org.openjdk.jmc.flightrecorder.rules.jdk.messages.internal.Messages;
import org.openjdk.jmc.flightrecorder.rules.util.RulesToolkit.EventAvailability;
import org.quickperf.issue.PerfIssue;
import org.quickperf.issue.VerifiablePerformanceIssue;
import org.quickperf.jvm.jfr.annotation.ExpectNoJvmIssue;
import org.quickperf.jvm.jfr.annotation.JfrAnnotationBuilder;
import org.quickperf.unit.Count;

import java.util.*;
import java.util.concurrent.RunnableFuture;

import static org.assertj.core.api.Assertions.assertThat;

public class JmcRuleCountMeasureExtractorTest {

    private static final TypedResult<IQuantity> STACK_DEPTH = new TypedResult<>("stackDepth", "Stack depth",
            "The stack depth.", UnitLookup.NUMBER, IQuantity.class);

    private static final TypedResult<String> CALL_SITE = new TypedResult<>("callSite", "Call site",
            "The most common call site.", UnitLookup.PLAIN_TEXT, String.class);

    private static final TypedCollectionResult<String> EVENT_TYPES = new TypedCollectionResult<>("eventTypes",
            "Event types", "The event types.", UnitLookup.PLAIN_TEXT, String.class);

    private static final TypedPreference<IQuantity> WARNING_LIMIT = new TypedPreference<>("warningLimit",
            "Warning limit", "The warning limit.", UnitLookup.NUMBER, UnitLookup.NUMBER_UNITY.quantity(20));

    private static final IRule STUB_RULE = new StubRule();

    private final JmcRuleCountMeasureExtractor extractor = JmcRuleCountMeasureExtractor.INSTANCE;

    @Test
    public void should_keep_the_score_of_a_result_having_one() {

        IResult result = aResultOf(STUB_RULE).setSeverity(Severity.INFO)
                                             .addResult(TypedResult.SCORE, UnitLookup.NUMBER_UNITY.quantity(72))
                                             .setSummary("Summary.")
                                             .build();

        Count jmcRuleCount = extractor.buildJmcRuleCountFrom(result);

        assertThat(jmcRuleCount.getValue()).isEqualTo(72L);
        assertThat(jmcRuleCount.getComment()).contains("Rule: Stub Rule")
                                             .contains("Severity: INFO")
                                             .contains("Score: 72")
                                             .contains("Message: Summary.");

    }

    @Test
    public void should_give_the_score_of_75_to_a_warning_result_without_score() {

        IResult result = aResultOf(new FullGcRule()).setSeverity(Severity.WARNING)
                                                    .setSummary("Full GC detected.")
                                                    .build();

        Count jmcRuleCount = extractor.buildJmcRuleCountFrom(result);

        assertThat(jmcRuleCount.getValue()).isEqualTo(75L);
        assertThat(jmcRuleCount.getComment()).contains("Severity: WARNING")
                                             .contains("Score: 75");

    }

    @Test
    public void should_give_the_score_of_25_to_an_info_result_without_score() {

        IResult result = aResultOf(STUB_RULE).setSeverity(Severity.INFO).build();

        Count jmcRuleCount = extractor.buildJmcRuleCountFrom(result);

        assertThat(jmcRuleCount.getValue()).isEqualTo(25L);

    }

    @Test
    public void should_give_the_score_of_0_to_an_ok_result_without_score() {

        IResult result = aResultOf(STUB_RULE).setSeverity(Severity.OK).build();

        Count jmcRuleCount = extractor.buildJmcRuleCountFrom(result);

        assertThat(jmcRuleCount.getValue()).isEqualTo(0L);

    }

    @Test
    public void should_give_the_score_of_minus_1_to_a_not_applicable_result_without_score() {

        IResult notApplicableResult = aResultOf(STUB_RULE).setSeverity(Severity.NA).build();
        IResult resultWithoutSeverity = aResultOf(STUB_RULE).build();

        assertThat(extractor.buildJmcRuleCountFrom(notApplicableResult).getValue()).isEqualTo(-1L);
        assertThat(extractor.buildJmcRuleCountFrom(resultWithoutSeverity).getValue()).isEqualTo(-1L);

    }

    @Test
    @SuppressWarnings("unchecked")
    public void should_fail_with_the_default_score_only_for_a_warning_result_without_score() {

        ExpectNoJvmIssue expectNoJvmIssueWithDefaultScore = JfrAnnotationBuilder.expectNoJvmIssue();
        VerifiablePerformanceIssue<ExpectNoJvmIssue, JmcRulesMeasure> verifier = JmcRulesPerfVerifier.INSTANCE;

        IResult warningResult = aResultOf(STUB_RULE).setSeverity(Severity.WARNING).setSummary("Warning.").build();
        IResult infoResult = aResultOf(STUB_RULE).setSeverity(Severity.INFO).setSummary("Info.").build();

        PerfIssue perfIssueWithWarningResult = verifier.verifyPerfIssue(expectNoJvmIssueWithDefaultScore,
                measureOf(warningResult, infoResult));
        PerfIssue perfIssueWithInfoResult = verifier.verifyPerfIssue(expectNoJvmIssueWithDefaultScore,
                measureOf(infoResult));

        assertThat(perfIssueWithWarningResult.getDescription()).contains("Score: 75")
                                                               .contains("Message: Warning.")
                                                               .doesNotContain("Message: Info.");
        assertThat(perfIssueWithInfoResult).isSameAs(PerfIssue.NONE);

    }

    @Test
    public void should_not_count_the_rules_checking_the_jfr_configuration_the_environment_or_security() {

        List<IResult> warningResultsWithoutScore = Arrays.asList(
                aResultOf(new StackDepthSettingRule()).setSeverity(Severity.WARNING).build(),
                aResultOf(new PasswordsInArgumentsRule()).setSeverity(Severity.WARNING).build(),
                aResultOf(new PasswordsInEnvironmentRule()).setSeverity(Severity.WARNING).build(),
                aResultOf(new PasswordsInSystemPropertiesRule()).setSeverity(Severity.WARNING).build(),
                aResultOf(new JfrPeriodicEventsFixRule()).setSeverity(Severity.WARNING).build(),
                aResultOf(new FlightRecordingSupportRule()).setSeverity(Severity.WARNING).build(),
                aResultOf(new FullGcRule()).setSeverity(Severity.WARNING).build());

        List<Count> jmcRuleCounts = extractor.buildJmcRuleCountsFrom(warningResultsWithoutScore);

        assertThat(jmcRuleCounts).hasSize(1);
        assertThat(jmcRuleCounts.get(0).getComment()).contains("Rule: " + new FullGcRule().getName());

    }

    @Test
    public void should_report_the_message_with_its_placeholders_if_jmc_cannot_populate_it() {

        IPreferenceValueProvider nullPreferences = new IPreferenceValueProvider() {
            @Override
            public <T> T getPreferenceValue(TypedPreference<T> preference) {
                return null;
            }
        };
        IResult result = ResultBuilder.createFor(STUB_RULE, nullPreferences)
                                      .setSeverity(Severity.WARNING)
                                      .setSummary("Keep the score below {warningLimit} & retry.")
                                      .build();

        Count jmcRuleCount = extractor.buildJmcRuleCountFrom(result);

        assertThat(jmcRuleCount.getValue()).isEqualTo(75L);
        assertThat(messageOf(jmcRuleCount)).isEqualTo("Keep the score below {warningLimit} & retry.");

    }

    @Test
    public void should_populate_the_message_templates_with_the_result_values_and_the_rule_preferences() {

        IResult result = aResultOf(STUB_RULE).setSeverity(Severity.INFO)
                                             .addResult(STACK_DEPTH, UnitLookup.NUMBER_UNITY.quantity(64))
                                             .addResult(CALL_SITE, "org.MyClass.myMethod(int)")
                                             .setSummary("The stack depth is {stackDepth}.")
                                             .setExplanation("The most common call site is '{callSite}'.")
                                             .setSolution("Keep the score below {warningLimit}.")
                                             .build();

        Count jmcRuleCount = extractor.buildJmcRuleCountFrom(result);

        // JMC displays the numbers with the default locale
        assertThat(messageOf(jmcRuleCount)).isEqualTo("The stack depth is " + displayed(64) + "." + "\n"
                                                    + "The most common call site is 'org.MyClass.myMethod(int)'." + "\n"
                                                    + "Keep the score below " + displayed(20) + ".");

    }

    @Test
    public void should_populate_a_collection_placeholder_with_one_line_per_value() {

        IResult result = aResultOf(STUB_RULE).setSeverity(Severity.INFO)
                                             .addResult(EVENT_TYPES, Arrays.asList("Allocation", "Exception"))
                                             .setSummary("Truncated stack traces: {eventTypes}")
                                             .build();

        Count jmcRuleCount = extractor.buildJmcRuleCountFrom(result);

        assertThat(messageOf(jmcRuleCount)).isEqualTo("Truncated stack traces: " + "\n"
                                                    + " * Allocation" + "\n"
                                                    + " * Exception");

    }

    @Test
    public void should_display_the_text_following_a_collection_placeholder_on_a_new_line() {

        IResult result = aResultOf(STUB_RULE).setSeverity(Severity.INFO)
                                             .addResult(EVENT_TYPES, Arrays.asList("Allocation", "Exception"))
                                             .setSummary("Truncated stack traces: {eventTypes} Increase the stack depth.")
                                             .setExplanation("Event types: {eventTypes}\nCheck them.")
                                             .build();

        Count jmcRuleCount = extractor.buildJmcRuleCountFrom(result);

        assertThat(messageOf(jmcRuleCount)).isEqualTo("Truncated stack traces: " + "\n"
                                                    + " * Allocation" + "\n"
                                                    + " * Exception" + "\n"
                                                    + "Increase the stack depth." + "\n"
                                                    + "Event types: " + "\n"
                                                    + " * Allocation" + "\n"
                                                    + " * Exception" + "\n"
                                                    + "Check them.");

    }

    @Test
    public void should_replace_the_doubled_apostrophes_of_the_templates_and_keep_the_ones_of_the_values() {

        IResult result = aResultOf(STUB_RULE).setSeverity(Severity.INFO)
                                             .addResult(CALL_SITE, "org.MyClass.myMethod('')")
                                             .setSummary("The most common call site is ''{callSite}''.")
                                             .build();

        Count jmcRuleCount = extractor.buildJmcRuleCountFrom(result);

        assertThat(messageOf(jmcRuleCount)).isEqualTo("The most common call site is 'org.MyClass.myMethod('')'.");

    }

    @Test
    public void should_display_the_quoted_values_of_a_jmc_message_between_single_apostrophes() {

        String jmcTemplate = Messages.getString(Messages.AutoboxingRule_RESULT_MOST_AUTOBOXED_TYPE);
        IResult result = aResultOf(new AutoBoxingRule()).setSeverity(Severity.INFO)
                                                        .addResult(AutoBoxingRule.LARGEST_ALLOCATED_TYPE,
                                                                   MethodToolkit.typeFromBinaryJLS("java.lang.Integer"))
                                                        .setSummary(jmcTemplate)
                                                        .build();

        Count jmcRuleCount = extractor.buildJmcRuleCountFrom(result);

        assertThat(jmcTemplate).contains("''{largestAllocatedType}''");
        assertThat(messageOf(jmcRuleCount)).contains("'java.lang.Integer'")
                                           .doesNotContain("''");

    }

    @Test
    public void should_separate_the_message_parts_and_skip_the_missing_ones() {

        IResult result = aResultOf(STUB_RULE).setSeverity(Severity.INFO)
                                             .setSummary("Summary.")
                                             .setExplanation(" ")
                                             .setSolution("Solution.")
                                             .build();

        Count jmcRuleCount = extractor.buildJmcRuleCountFrom(result);

        assertThat(messageOf(jmcRuleCount)).isEqualTo("Summary." + "\n" + "Solution.");

    }

    @Test
    public void should_keep_the_line_breaks_of_a_message_part() {

        IResult result = aResultOf(STUB_RULE).setSeverity(Severity.INFO)
                                             .setExplanation("\nFirst line. \n Second line.")
                                             .build();

        Count jmcRuleCount = extractor.buildJmcRuleCountFrom(result);

        assertThat(messageOf(jmcRuleCount)).isEqualTo("First line." + "\n" + "Second line.");

    }

    @Test
    public void should_keep_the_angle_brackets_and_ampersands_of_the_templates_and_of_the_values() {

        IResult result = aResultOf(STUB_RULE).setSeverity(Severity.INFO)
                                             .addResult(CALL_SITE, "java.util.ArrayList.<init>(int)")
                                             .setSummary("Increase the '-XX:FlightRecorderOptions=stackdepth=<value>' value & retry.")
                                             .setExplanation("The most common call site is '{callSite}'.")
                                             .build();

        Count jmcRuleCount = extractor.buildJmcRuleCountFrom(result);

        assertThat(messageOf(jmcRuleCount)).isEqualTo("Increase the '-XX:FlightRecorderOptions=stackdepth=<value>' value & retry." + "\n"
                                                    + "The most common call site is 'java.util.ArrayList.<init>(int)'.");

    }

    private static ResultBuilder aResultOf(IRule rule) {
        return ResultBuilder.createFor(rule, IPreferenceValueProvider.DEFAULT_VALUES);
    }

    private JmcRulesMeasure measureOf(IResult... results) {
        List<Count> jmcRuleCounts = new ArrayList<>();
        for (IResult result : results) {
            jmcRuleCounts.add(extractor.buildJmcRuleCountFrom(result));
        }
        return new JmcRulesMeasure(jmcRuleCounts);
    }

    private static String displayed(long number) {
        return UnitLookup.NUMBER_UNITY.quantity(number).displayUsing(IDisplayable.AUTO);
    }

    private static String messageOf(Count jmcRuleCount) {
        String comment = jmcRuleCount.getComment();
        String message = comment.substring(comment.indexOf("Message: ") + "Message: ".length());
        return message.replaceAll("\\s+$", "");
    }

    private static class StubRule implements IRule {

        @Override
        public String getId() {
            return "StubRule";
        }

        @Override
        public String getTopic() {
            return "stub";
        }

        @Override
        public String getName() {
            return "Stub Rule";
        }

        @Override
        public Map<String, EventAvailability> getRequiredEvents() {
            return Collections.emptyMap();
        }

        @Override
        public RunnableFuture<IResult> createEvaluation(IItemCollection items,
                                                        IPreferenceValueProvider preferenceValueProvider,
                                                        IResultValueProvider dependencyResults) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Collection<TypedPreference<?>> getConfigurationAttributes() {
            return Collections.<TypedPreference<?>>singletonList(WARNING_LIMIT);
        }

        @Override
        public Collection<TypedResult<?>> getResults() {
            return Arrays.<TypedResult<?>>asList(TypedResult.SCORE, STACK_DEPTH, CALL_SITE, EVENT_TYPES);
        }

    }

}
