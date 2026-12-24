package no.entur.protobuf.json.transcode;

import no.entur.protobuf.json.plan.MessagePlan;
import no.entur.protobuf.json.plan.MessagePlan.FieldInfo;

import java.util.HashSet;
import java.util.Set;

/**
 * Keeps track of the fields of a message while they are read: which fields may still be written, and how far the array or
 * object of the current repeated or map field has come. It is started when its first value is written, and ended when
 * another field follows.
 */

final class MessageFields {

    enum RepeatedFieldState {
        /** no value written yet, e.g. because only unknown closed enum values were read */
        NOT_STARTED,
        STARTED,
        /** started, and all values are anonymized */
        ANONYMIZED,
        /** replaced as a whole; the remaining values are skipped */
        PRUNED
    }

    private final MessagePlan plan;
    private int lastNumber;

    private FieldInfo repeatedField; // current repeated or map field
    private Set<String> mapKeys;     // keys of the current map field

    RepeatedFieldState state = RepeatedFieldState.NOT_STARTED;

    MessageFields(MessagePlan plan) {
        this.plan = plan;
    }

    /**
     * @return the current repeated or map field, or null
     */

    FieldInfo getRepeatedField() {
        return repeatedField;
    }

    boolean isCurrentRepeatedField(int number) {
        return repeatedField != null && repeatedField.number == number;
    }

    /**
     * @return true if the array or object of the current repeated or map field is started, and must be ended
     */

    boolean isStarted() {
        return state == RepeatedFieldState.STARTED || state == RepeatedFieldState.ANONYMIZED;
    }

    boolean isAnonymized() {
        return state == RepeatedFieldState.ANONYMIZED;
    }

    boolean isPruned() {
        return state == RepeatedFieldState.PRUNED;
    }

    /**
     * Move on to another field. The array or object of the previous repeated field must have been ended.
     *
     * @param number field number
     * @return the field, or null if it must be skipped: unknown fields, extensions, and fields which are out of order
     */

    FieldInfo next(int number) {
        repeatedField = null;
        FieldInfo field = plan.getField(number);
        if (field == null || number <= lastNumber) {
            return null;
        }
        lastNumber = number;
        if (field.repeated) {
            repeatedField = field;
            state = RepeatedFieldState.NOT_STARTED;
        }
        if (field.map) {
            clearMapKeys();
        }
        return field;
    }

    private void clearMapKeys() {
        if (mapKeys == null) {
            mapKeys = new HashSet<>();
        } else {
            mapKeys.clear();
        }
    }

    /**
     * @return true if the current map field has no entry with the key yet, so that no JSON key is written twice
     */

    boolean addMapKey(String key) {
        return mapKeys.add(key);
    }
}
