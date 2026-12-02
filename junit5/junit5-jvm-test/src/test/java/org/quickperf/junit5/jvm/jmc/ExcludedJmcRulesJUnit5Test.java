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
package org.quickperf.junit5.jvm.jmc;

import org.junit.jupiter.api.Test;
import org.quickperf.junit5.JUnit5Tests;
import org.quickperf.junit5.JUnit5Tests.JUnit5TestsResult;
import org.quickperf.junit5.QuickPerfTest;
import org.quickperf.jvm.jfr.annotation.ExpectNoJvmIssue;

import static org.assertj.core.api.Assertions.assertThat;

public class ExcludedJmcRulesJUnit5Test {

    @QuickPerfTest
    public static class ClassWithAPasswordInATestMethodName {

        // With a score of 0, the test fails and the report lists every evaluated rule, except the not applicable ones
        @ExpectNoJvmIssue(score = 0)
        @Test
        public void should_check_the_password() {
        }

    }

    @Test public void
    should_not_report_the_jmc_rules_checking_the_jfr_configuration_the_environment_or_security() {

        // GIVEN
        Class<?> testClass = ClassWithAPasswordInATestMethodName.class;
        JUnit5Tests jUnit5Tests = JUnit5Tests.createInstance(testClass);

        // WHEN
        JUnit5TestsResult jUnit5TestsResult = jUnit5Tests.run();

        // THEN
        assertThat(jUnit5TestsResult.getNumberOfFailures()).isOne();

        String errorReport = jUnit5TestsResult.getErrorReport();
        assertThat(errorReport).contains("JMC rules are expected to have score less than <0>.")
                               .contains("Rule: Duplicated Flags")
                               .doesNotContain("Rule: Stackdepth Setting")
                               .doesNotContain("Rule: Passwords in Java Arguments")
                               .doesNotContain("Rule: Passwords in Environment Variables")
                               .doesNotContain("Rule: Passwords in System Properties")
                               .doesNotContain("Rule: JFR Periodic Events Fix")
                               .doesNotContain("Rule: Flight Recording Support");

    }

}
