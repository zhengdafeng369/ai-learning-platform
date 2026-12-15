package com.ai.learning.framework.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GradeCatalogTest {

    @Test
    void catalogCoversThreeStagesAndTwelveGrades() {
        assertEquals(12, GradeCatalog.GRADES.size());
        assertEquals(6, GradeCatalog.STAGES.get("小学").size());
        assertEquals(3, GradeCatalog.STAGES.get("初中").size());
        assertEquals(3, GradeCatalog.STAGES.get("高中").size());
        assertTrue(GradeCatalog.GRADES.contains("小学三年级"));
        assertTrue(GradeCatalog.GRADES.contains("初中一年级"));
        assertTrue(GradeCatalog.GRADES.contains("高中三年级"));
    }

    @Test
    void legacyValuesAreNormalized() {
        assertEquals("小学一年级", GradeCatalog.normalize("一年级"));
        assertEquals("小学六年级", GradeCatalog.normalize("六年级"));
        assertEquals("初中一年级", GradeCatalog.normalize("初一"));
        assertEquals("初中三年级", GradeCatalog.normalize("初三"));
        assertEquals("高中二年级", GradeCatalog.normalize("高二"));
    }

    @Test
    void combinedValuesStayUntouched() {
        assertEquals("初中一年级", GradeCatalog.normalize("初中一年级"));
        assertEquals("高中三年级", GradeCatalog.normalize(" 高中三年级 "));
    }

    @Test
    void classCodesAreNormalized() {
        assertEquals(12, GradeCatalog.CODES.size());
        assertEquals("小学一年级", GradeCatalog.normalize("G1"));
        assertEquals("初中二年级", GradeCatalog.normalize("C2"));
        assertEquals("高中三年级", GradeCatalog.normalize("H3"));
        assertEquals("小学五年级", GradeCatalog.normalize("PRIMARY_5"));
    }

    @Test
    void knowledgeLabelsRoundTrip() {
        assertEquals("八年级", GradeCatalog.knowledgeLabel("初中二年级"));
        assertEquals("高一", GradeCatalog.knowledgeLabel("高中一年级"));
        assertEquals("一年级", GradeCatalog.knowledgeLabel("小学一年级"));
        assertEquals("八年级", GradeCatalog.knowledgeLabel("八年级"));
        assertEquals("初中二年级", GradeCatalog.fromKnowledgeLabel("八年级"));
        assertEquals("高中三年级", GradeCatalog.fromKnowledgeLabel("高三"));
        assertEquals("小学六年级", GradeCatalog.fromKnowledgeLabel("六年级"));
        assertNull(GradeCatalog.knowledgeLabel(null));
    }

    @Test
    void blankBecomesNull() {
        assertNull(GradeCatalog.normalize(null));
        assertNull(GradeCatalog.normalize(""));
        assertNull(GradeCatalog.normalize("   "));
    }

    @Test
    void unknownValueIsKeptSoValidationCanRejectIt() {
        assertEquals("九年级", GradeCatalog.normalize("九年级"));
        assertTrue(!GradeCatalog.GRADES.contains("九年级"));
    }
}
