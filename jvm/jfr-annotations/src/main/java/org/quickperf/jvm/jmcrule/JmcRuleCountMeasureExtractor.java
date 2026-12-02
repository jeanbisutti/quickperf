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

import org.openjdk.jmc.common.item.IItemCollection;
import org.openjdk.jmc.common.unit.IQuantity;
import org.openjdk.jmc.common.util.IPreferenceValueProvider;
import org.openjdk.jmc.flightrecorder.rules.*;
import org.openjdk.jmc.flightrecorder.rules.jdk.cpu.HighJvmCpuRule;
import org.openjdk.jmc.flightrecorder.rules.jdk.memory.GarbageCollectionInfoRule;
import org.openjdk.jmc.flightrecorder.rules.jdk.memory.GcStallRule;
import org.openjdk.jmc.flightrecorder.rules.jdk.memory.HeapInspectionRule;
import org.openjdk.jmc.flightrecorder.rules.jdk.memory.StringDeduplicationRule;
import org.openjdk.jmc.flightrecorder.rules.jdk.memory.SystemGcRule;
import org.quickperf.ExtractablePerformanceMeasure;
import org.quickperf.jvm.jfr.JfrRecording;
import org.quickperf.unit.Count;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RunnableFuture;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class JmcRuleCountMeasureExtractor implements ExtractablePerformanceMeasure<JfrRecording, JmcRulesMeasure> {

    public static final JmcRuleCountMeasureExtractor INSTANCE = new JmcRuleCountMeasureExtractor();
    //We need to ignore some rules which appear to throw NullPointerException in org.openjdk.jmc:flightrecorder.rules.jdk:8.x.y
    private static final List<Class<? extends IRule>> IGNORED_RULES = Arrays.asList(
            HighJvmCpuRule.class,
            GcStallRule.class,
            GarbageCollectionInfoRule.class,
            HeapInspectionRule.class,
            SystemGcRule.class,
            //Throws a NullPointerException when no GC happens during the test (no "after GC" jdk.GCHeapSummary event)
            StringDeduplicationRule.class
    );

    private static final String HTML_LINE_BREAK = "<br>";

    private static final Pattern NEW_LINE_WITH_SURROUNDING_SPACES = Pattern.compile("\\s*\\R\\s*");

    // A list followed by text in the same message part, as in "The {codeHeaps} code heap reached..."
    private static final Pattern LIST_END_FOLLOWED_BY_TEXT = Pattern.compile("</ul>\\s*+(?!<br>|$)");

    private JmcRuleCountMeasureExtractor() {
    }

    @Override
    public JmcRulesMeasure extractPerfMeasureFrom(JfrRecording jfrRecording) {

        IItemCollection jfrEvents = jfrRecording.getJfrEvents();
        List<IResult> ruleEvaluations = evaluateJmcRules(jfrEvents);

        List<Count> jmcRules = buildJmcRuleCountsFrom(ruleEvaluations);

        return new JmcRulesMeasure(jmcRules);

    }

    private List<IResult> evaluateJmcRules(IItemCollection jfrEvents) {
        List<IResult> ruleEvaluations = new ArrayList<>();
        Collection<IRule> rules = RuleRegistry.getRules().stream()
                .filter(r -> !IGNORED_RULES.contains(r.getClass()))
                .collect(Collectors.toList());
        for (IRule rule : rules) {
            RunnableFuture<IResult> future = rule.createEvaluation(jfrEvents,
                    IPreferenceValueProvider.DEFAULT_VALUES, new ResultProvider());
            future.run();
            IResult result;
            try {
                result = future.get();
            } catch (InterruptedException | ExecutionException e) {
                throw new IllegalStateException(e);
            }
            ruleEvaluations.add(result);
        }
        return ruleEvaluations;
    }

    List<Count> buildJmcRuleCountsFrom(List<IResult> ruleEvaluations) {
        List<Count> jmcRules = new ArrayList<>();
        for (IResult ruleEvaluation : ruleEvaluations) {
            Count ruleScore = buildJmcRuleCountFrom(ruleEvaluation);
            if (!ruleToExclude(ruleScore)) {
                jmcRules.add(ruleScore);
            }
        }
        return jmcRules;
    }

    private boolean ruleToExclude(Count ruleScore) {
        String ruleDescription = ruleScore.getComment();
        return ruleDescription.contains("Rule: TLAB Allocation Ratio")
               || ruleDescription.contains("Rule: Competing Processes")
               || ruleDescription.contains("Rule: Command Line Options Check")
               || ruleDescription.contains("Rule: Metaspace Live Set Trend")
               // These rules check the JVM/JFR configuration, the environment, or security, not the tested code.
               // For example, the test class and method names are arguments of the JVM running the test, and this JVM
               // inherits the environment variables: a test named "should_check_the_password" would fail.
               || ruleDescription.contains("Rule: Stackdepth Setting")
               || ruleDescription.contains("Rule: Passwords in Java Arguments")
               || ruleDescription.contains("Rule: Passwords in Environment Variables")
               || ruleDescription.contains("Rule: Passwords in System Properties")
               || ruleDescription.contains("Rule: JFR Periodic Events Fix")
               || ruleDescription.contains("Rule: Flight Recording Support");
    }

    Count buildJmcRuleCountFrom(IResult result) {
        StringWriter stringWriter = new StringWriter();

        PrintWriter printWriter = new PrintWriter(stringWriter);
        printWriter.println("Rule: " + result.getRule().getName());
        printWriter.println("Severity: " + result.getSeverity());
        long score = scoreOf(result);
        printWriter.println("Score: " + score);
        printWriter.println("Message: " + buildMessageFrom(result));

        String description = stringWriter.toString();
        return new Count(score, description);
    }

    // JMC 8 rules set TypedResult.SCORE in some results only (JMC 7 gave a score to every result).
    // Without it, the score is the limit of the severity: -1 (NA), 0 (OK), 25 (INFO), or 75 (WARNING).
    private static long scoreOf(IResult result) {
        IQuantity score = result.getResult(TypedResult.SCORE);
        if (score != null) {
            return score.longValue();
        }
        Severity severity = result.getSeverity();
        return severity == null ? -1L : (long) severity.getLimit();
    }

    private static String buildMessageFrom(IResult result) {
        List<String> messagePartsAsHtml = new ArrayList<>();
        for (String messageTemplate : Arrays.asList(result.getSummary(), result.getExplanation(), result.getSolution())) {
            if (messageTemplate != null && !messageTemplate.trim().isEmpty()) {
                messagePartsAsHtml.add(populateAsHtml(result, messageTemplate.trim()));
            }
        }
        String messageAsHtml = String.join(HTML_LINE_BREAK, messagePartsAsHtml);
        return HtmlToPlainTextTransformer.INSTANCE.convertHtmlToPlainText(messageAsHtml);
    }

    // JMC 8 messages are plain text templates, such as "{boxedAllocationRatio} of the total allocation".
    // The template is escaped, then populated with HTML-escaped values (withHtml = true), so that the HTML
    // to plain text conversion keeps text such as "-XX:FlightRecorderOptions=stackdepth=<value>".
    // A collection value becomes an HTML list, so the text following the list goes to a new line.
    private static String populateAsHtml(IResult result, String messageTemplate) {
        String templateAsHtml = escapeHtml(replaceDoubledApostrophes(messageTemplate));
        String messageAsHtml = populate(result, templateAsHtml);
        String messageWithLineBreaks = NEW_LINE_WITH_SURROUNDING_SPACES.matcher(messageAsHtml).replaceAll(HTML_LINE_BREAK);
        return LIST_END_FOLLOWED_BY_TEXT.matcher(messageWithLineBreaks).replaceAll("</ul>" + HTML_LINE_BREAK);
    }

    // A value that JMC cannot display (for example a null preference) must not hide the rule result:
    // the message is then reported with its placeholders.
    private static String populate(IResult result, String templateAsHtml) {
        try {
            return ResultToolkit.populateMessage(result, templateAsHtml, true);
        } catch (RuntimeException e) {
            return templateAsHtml;
        }
    }

    // JMC 8 does not format its messages with MessageFormat, so the templates keep the doubled apostrophes of their
    // properties file, as in "''{largestAllocatedType}''". The values are populated afterwards, so they are kept as is.
    private static String replaceDoubledApostrophes(String messageTemplate) {
        return messageTemplate.replace("''", "'");
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;")
                   .replace("<", "&lt;")
                   .replace(">", "&gt;");
    }

}