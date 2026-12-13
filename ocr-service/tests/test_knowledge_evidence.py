from sqlalchemy import create_engine, text

from app.service.ocr.task.knowledge import resolve_answer_knowledge


def test_resolver_separates_subquestions_and_preserves_unknown_names():
    engine = create_engine("sqlite://")
    with engine.begin() as db:
        db.execute(text("CREATE TABLE t_knowledge_point (id INTEGER, name TEXT, subject TEXT, grade TEXT, tenant_id INTEGER, deleted INTEGER, status INTEGER)"))
        db.execute(text("CREATE TABLE t_knowledge_directory (knowledge_id INTEGER, grade TEXT)"))
        db.execute(text("CREATE TABLE t_knowledge_point_alias (knowledge_id INTEGER, alias TEXT)"))
        db.execute(text("INSERT INTO t_knowledge_point VALUES (1,'二次函数图象','Math','九年级',NULL,0,1), (2,'二次函数图象','Math','高一',NULL,0,1)"))
        db.execute(text("INSERT INTO t_knowledge_point_alias VALUES (1,'抛物线图像')"))

        points = [
            {"name": "抛物线图像", "subquestion": "1", "outcome": "correct",
             "evidence": "正确读出对称轴", "application_complexity": 1},
            {"name": "二次函数图象", "subquestion": "2", "outcome": "wrong",
             "evidence": "误读交点坐标", "application_complexity": 2},
            {"name": "未知知识点", "outcome": "wrong"},
        ]
        evidence, links = resolve_answer_knowledge(db, points, "Math", "wrong", "JHighSchool_Math")
        assert [entry.get("knowledge_id") for entry in evidence] == ["1", "1", None]
        assert [entry["outcome"] for entry in evidence] == ["correct", "wrong", "uncertain"]
        assert [entry["subquestion"] for entry in evidence] == ["1", "2", ""]
        assert links == [(1, None)]
        assert db.execute(text("SELECT COUNT(*) FROM t_knowledge_point")).scalar_one() == 2
        blank, _ = resolve_answer_knowledge(db, points, "Math", "blank", "JHighSchool_Math")
        assert all(entry["outcome"] == "blank" and not entry["evidence"] for entry in blank)


def test_mock_grading_saves_independent_point_outcomes():
    import json
    from types import SimpleNamespace
    from unittest.mock import Mock

    from app.service.ocr.task.grading import grade_new_questions

    db = Mock()
    db.execute.return_value.lastrowid = 81
    db.execute.return_value.fetchall.return_value = [SimpleNamespace(id=9, name="函数图象", grade="九年级")]
    model = Mock()
    model.classify_complexity.return_value = {0: 2}
    model.correct_paper.return_value = [{
        "global_id": "q1", "grade_status": "wrong", "standard_answer": "参考",
        "knowledge_points": [
            {"name": "函数图象", "subquestion": "1", "outcome": "correct", "evidence": "读出对称轴"},
            {"name": "函数图象", "subquestion": "2", "outcome": "wrong", "evidence": "交点横坐标符号错误"},
        ],
    }]
    practice = SimpleNamespace(id=2, student_code="student", tenant_id=None)
    grade_new_questions(db, practice, model, [{
        "number": 1, "global_id": "q1", "type": "问答题", "content": "根据函数图象解答。",
        "student_answer": "对称轴为零，交点横坐标为负二",
    }], "JHighSchool_Math", "Math")

    writes = [call.args[1] for call in db.execute.call_args_list
              if "INSERT INTO t_student_answer" in str(call.args[0])]
    assert len(writes) == 1
    assert writes[0]["gs"] == "wrong"
    evidence = json.loads(writes[0]["kp"])
    assert [(item["knowledge_id"], item["subquestion"], item["outcome"]) for item in evidence] == [
        ("9", "1", "correct"), ("9", "2", "wrong"),
    ]
