package com.jlshell.preview;

import com.github.difflib.DiffUtils;
import com.github.difflib.patch.*;
import java.util.*;

/** A bounded line diff. Large unrelated regions are shown as a single replacement. */
final class TextDiff {
    record Change(int oldStart, int oldCount, int newStart, int newCount) {}
    static java.util.List<Change> compare(String before, String after) {
        var left = Arrays.asList(before.split("\n", -1));
        var right = Arrays.asList(after.split("\n", -1));
        int prefix = 0;
        while (prefix < Math.min(left.size(), right.size()) && left.get(prefix).equals(right.get(prefix))) prefix++;
        int leftEnd = left.size(), rightEnd = right.size();
        while (leftEnd > prefix && rightEnd > prefix && left.get(leftEnd - 1).equals(right.get(rightEnd - 1))) {
            leftEnd--; rightEnd--;
        }
        if (leftEnd == prefix && rightEnd == prefix) return java.util.List.of();
        var oldRegion = left.subList(prefix, leftEnd);
        var newRegion = right.subList(prefix, rightEnd);
        if ((long) oldRegion.size() * newRegion.size() > 4_000_000) {
            return java.util.List.of(new Change(prefix, oldRegion.size(), prefix, newRegion.size()));
        }
        int offset = prefix;
        return DiffUtils.diff(oldRegion, newRegion).getDeltas().stream().map(delta -> new Change(
                offset + delta.getSource().getPosition(), delta.getSource().size(),
                offset + delta.getTarget().getPosition(), delta.getTarget().size())).toList();
    }
}
