package com.bytebyteboot.sentinel.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class StreamUnmaskerTest {

    private final Mask mask = new Mask("");

    private StreamUnmasker unmasker() { return new StreamUnmasker(mask); }

    /** Cuts the answer at every possible place, in two and in three pieces. The result must always be the same. */
    @Test
    void worksForEveryPossibleCut() {
        mask.hide(PiiType.PHONE, "98765 43210");
        mask.hide(PiiType.EMAIL, "asha@example.com");
        String answer = "Call [PHONE_1] or [EMAIL_1]. See [1] and a[0]. [PHONE_1]";
        String expected = "Call 98765 43210 or asha@example.com. See [1] and a[0]. 98765 43210";

        for (int i = 0; i <= answer.length(); i++) {
            for (int j = i; j <= answer.length(); j++) {
                StreamUnmasker stream = unmasker();
                String sent = stream.push(answer.substring(0, i)) + stream.push(answer.substring(i, j))
                        + stream.push(answer.substring(j)) + stream.finish();
                assertThat(sent).as("cut at %d and %d", i, j).isEqualTo(expected);
            }
        }
    }

    @Test
    void neverSendsHalfAPlaceholder() {
        mask.hide(PiiType.PHONE, "98765 43210");
        StreamUnmasker stream = unmasker();
        assertThat(stream.push("Call [PHO")).isEqualTo("Call ");
        assertThat(stream.push("NE_1] now")).isEqualTo("98765 43210 now");
    }

    @Test
    void doesNotKeepNormalTextBack() {
        mask.hide(PiiType.PHONE, "98765 43210");
        assertThat(unmasker().push("a list: [one, two")).isEqualTo("a list: [one, two");
    }
}
