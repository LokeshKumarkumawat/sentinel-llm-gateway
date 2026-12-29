package com.bytebyteboot.sentinel.cache;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.ai.transformers.TransformersEmbeddingModel;

/**
 * Not a normal test. It prints a table that helps you to choose min-similarity. Run it with -Deval=true.
 */
@EnabledIfSystemProperty(named = "eval", matches = "true")
class CacheThresholdTest {

    record Scored(boolean same, boolean checkSaysSame, double similarity) {
    }

    @Test
    void printTable() throws Exception {
        TransformersEmbeddingModel model = new TransformersEmbeddingModel();
        model.setResourceCacheDirectory("./.models");
        model.afterPropertiesSet();

        List<Scored> pairs = SameQuestionTest.pairs().stream()
                .map(p -> new Scored(p.same(), SameQuestion.check(p.a(), p.b()), cosine(model.embed(p.a()), model.embed(p.b()))))
                .toList();

        System.out.println("limit | repeats found | wrong answers | with the second check: found | wrong");
        for (double limit : new double[]{0.70, 0.80, 0.90, 0.95, 0.99}) {
            System.out.printf("%.2f  | %13d | %13d | %28d | %5d%n", limit,
                    pairs.stream().filter(p -> p.same() && p.similarity() >= limit).count(),
                    pairs.stream().filter(p -> !p.same() && p.similarity() >= limit).count(),
                    pairs.stream().filter(p -> p.same() && p.checkSaysSame() && p.similarity() >= limit).count(),
                    pairs.stream().filter(p -> !p.same() && p.checkSaysSame() && p.similarity() >= limit).count());
        }
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0, lengthA = 0, lengthB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            lengthA += a[i] * a[i];
            lengthB += b[i] * b[i];
        }
        return dot / Math.sqrt(lengthA * lengthB);
    }
}
