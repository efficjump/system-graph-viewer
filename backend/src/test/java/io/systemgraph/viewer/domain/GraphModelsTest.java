package io.systemgraph.viewer.domain;

import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GraphModelsTest {

    @Test
    void canonicalizesBlankAndMissingTableSchemasToTheSameIdentity() {
        TableInfo missingSchema = new TableInfo(null, "orders", "TABLE", null, List.of(), List.of());
        TableInfo blankSchema = new TableInfo("  ", " orders ", "TABLE", null, List.of(), List.of());

        assertThat(blankSchema.schema()).isEqualTo(missingSchema.schema()).isNull();
        assertThat(blankSchema.name()).isEqualTo(missingSchema.name()).isEqualTo("orders");
    }
}
