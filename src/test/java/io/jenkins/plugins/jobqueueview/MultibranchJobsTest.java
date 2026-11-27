package io.jenkins.plugins.jobqueueview;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class MultibranchJobsTest {

    @Test
    void emptyPatternMeansNoBranches() {
        assertNull(MultibranchJobs.branchPattern(null));
        assertNull(MultibranchJobs.branchPattern(""));
        assertNull(MultibranchJobs.branchPattern("   "));
    }

    @Test
    void exactNames() {
        Pattern p = MultibranchJobs.branchPattern("master  develop");
        assertTrue(p.matcher("master").matches());
        assertTrue(p.matcher("develop").matches());
        assertFalse(p.matcher("master2").matches());
        assertFalse(p.matcher("Master").matches(), "case-sensitive");
        assertFalse(p.matcher("feature/master").matches());
    }

    @Test
    void wildcards() {
        Pattern p = MultibranchJobs.branchPattern("release/* *-hotfix");
        assertTrue(p.matcher("release/1.0").matches());
        assertTrue(p.matcher("release/1.x/rc").matches(), "* also matches /");
        assertTrue(p.matcher("abc-hotfix").matches());
        assertFalse(p.matcher("release").matches());
        assertFalse(p.matcher("master").matches());

        assertTrue(MultibranchJobs.branchPattern("*").matcher("feature/x").matches());
    }

    @Test
    void regexCharactersAreLiteral() {
        Pattern p = MultibranchJobs.branchPattern("v1.0 a+b");
        assertTrue(p.matcher("v1.0").matches());
        assertFalse(p.matcher("v1x0").matches());
        assertTrue(p.matcher("a+b").matches());
        assertFalse(p.matcher("aab").matches());
    }
}
