package no.entur.protobuf.json.lite;

import static com.google.common.truth.Truth.assertThat;

import com.google.protobuf.ByteString;
import com.google.protobuf_test_messages.proto3.TestMessagesProto3.TestAllTypesProto3.NestedEnum;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Shrinking can remove the generic signatures of the accessors.
 */
public class LiteWithoutSignaturesTest {

    /** the accessors of a message class with repeated and map fields */
    @SuppressWarnings("rawtypes")
    public abstract static class WithoutSignatures {
        public static final int KINDS_FIELD_NUMBER = 1;
        public static final int KIND_BY_NAME_FIELD_NUMBER = 2;
        public static final int NAMES_FIELD_NUMBER = 3;

        public abstract List getKindsList();

        public abstract int getKindsCount();

        public abstract NestedEnum getKinds(int index);

        public abstract List getKindsValueList();

        public abstract int getKindsValue(int index);

        public abstract Map getKindByName();

        public abstract Map getKindByNameMap();

        public abstract NestedEnum getKindByNameOrThrow(String key);

        public abstract Map getKindByNameValue();

        public abstract Map getKindByNameValueMap();

        public abstract int getKindByNameValueOrThrow(String key);

        // the other accessors are also removed
        public abstract List getNamesList();

        // a repeated message field item, and a field item_or_builder
        public static final int ITEM_FIELD_NUMBER = 4;
        public static final int ITEM_OR_BUILDER_FIELD_NUMBER = 5;

        public abstract List getItemList();

        public abstract int getItemCount();

        public abstract List getItemOrBuilderList();

        public abstract String getItemOrBuilder();
    }

    @Test
    public void findsTheAccessorsOfEnumNumbers() {
        // needed to write unknown values
        LiteFieldInfo[] fields = new LiteMessagePlan.Plans().get(WithoutSignatures.class).fields;

        assertThat(fields).hasLength(5);
        assertThat(fields[0].valueType).isEqualTo(LiteValueType.ENUM);
        assertThat(fields[0].valueGetter.getName()).isEqualTo("getKindsValueList");
        assertThat(fields[1].valueType).isEqualTo(LiteValueType.ENUM);
        assertThat(fields[1].valueGetter.getName()).isEqualTo("getKindByNameValueMap");
        assertThat(fields[2].valueType).isEqualTo(LiteValueType.DYNAMIC);
    }

    @Test
    public void doesNotTakeTheListOfAnotherField() {
        LiteFieldInfo[] fields = new LiteMessagePlan.Plans().get(WithoutSignatures.class).fields;

        assertThat(fields[3].getter.getName()).isEqualTo("getItemList");
        assertThat(fields[4].getter.getName()).isEqualTo("getItemOrBuilder");
    }

    @Test
    public void findsTheTypeOfByteStrings() {
        ByteString copied = ByteString.copyFromUtf8("a");
        assertThat(LiteValueType.ofValue(copied)).isEqualTo(LiteValueType.BYTES);
        assertThat(LiteValueType.ofValue(copied.concat(copied))).isEqualTo(LiteValueType.BYTES);
    }
}
