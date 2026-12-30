package com.learning.rag.prompt;

import com.learning.rag.config.AppPromptProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PromptManagerTest {

    @Test
    void loadsVersionedTemplatesAndRendersLiterally() {
        AppPromptProperties props = new AppPromptProperties();
        props.setVersion("v1");
        PromptManager manager = new PromptManager(props);

        assertThat(manager.getActiveVersion()).isEqualTo("v1");
        assertThat(manager.getSystemPrompt()).contains("<context_source>");

        String rendered = manager.renderUserPrompt("100% safe {json} {{question}}", "What is 50% of $100?");
        assertThat(rendered)
                .contains("100% safe {json} What is 50% of $100?")
                .contains("User Question:\nWhat is 50% of $100?");
    }

    @Test
    void rejectsInvalidVersionOrMissingTemplate() {
        AppPromptProperties badVersion = new AppPromptProperties();
        badVersion.setVersion("../secret");
        assertThatThrownBy(() -> new PromptManager(badVersion).getSystemPrompt())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Invalid prompt version");

        AppPromptProperties missingVersion = new AppPromptProperties();
        missingVersion.setVersion("v99");
        assertThatThrownBy(() -> new PromptManager(missingVersion).getSystemPrompt())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not found on classpath");
    }
}

