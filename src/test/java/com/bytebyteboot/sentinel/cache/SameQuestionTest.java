package com.bytebyteboot.sentinel.cache;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

class SameQuestionTest {

    record Pair(boolean same, String a, String b) {
    }

    /**
     * Reads cache-pairs.txt. Add the questions of your own users to that file.
     */
    static List<Pair> pairs() throws Exception {
        try (var in = SameQuestionTest.class.getResourceAsStream("/cache-pairs.txt")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .filter(line -> line.contains("|") && !line.startsWith("#"))
                    .map(line -> line.split("\\|"))
                    .map(p -> new Pair(p[0].strip().equals("SAME"), p[1].strip(), p[2].strip()))
                    .toList();
        }
    }

    /**
     * One wrong answer from the cache is worse than a hundred missed hits.
     */
    @Test
    void neverSaysSameForADifferentQuestion() throws Exception {
        assertThat(pairs()).filteredOn(p -> !p.same()).noneMatch(p -> SameQuestion.check(p.a(), p.b()));
    }

    @Test
    void stillFindsEnoughRealRepeats() throws Exception {
        long same = pairs().stream().filter(Pair::same).count();
        long found = pairs().stream().filter(p -> p.same() && SameQuestion.check(p.a(), p.b())).count();
        System.out.println("Cache check: " + found + " of " + same + " repeats found");
        assertThat(found).isGreaterThanOrEqualTo(7);
    }
}

