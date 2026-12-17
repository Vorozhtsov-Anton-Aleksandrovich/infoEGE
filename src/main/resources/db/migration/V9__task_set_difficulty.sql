ALTER TABLE task_set ADD COLUMN difficulty INT NOT NULL DEFAULT 3 CHECK (difficulty BETWEEN 1 AND 5);

UPDATE task_set s
SET difficulty = levels.difficulty
FROM (
    SELECT i.task_set_id, round(avg(t.difficulty))::int AS difficulty
    FROM task_set_item i JOIN task t ON t.id = i.task_id
    GROUP BY i.task_set_id
) levels
WHERE s.id = levels.task_set_id;
