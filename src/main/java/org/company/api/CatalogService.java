package org.company.api;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.company.api.Models.*;

@ApplicationScoped
@Transactional
public class CatalogService {
    private static final String PROJECTS = """
            SELECT "Id", "Key", "Name", "Description", created_at FROM "Projects"
            """;
    private static final String SPRINTS = """
            SELECT "Id", "Name", "StartDate", "EndDate", "State", "ProjectId" FROM "Sprints"
            """;
    private static final String STORIES = "SELECT id, name, description, status, project_id, sprint_id, story_points FROM stories";
    private static final List<String> STATUSES = List.of("New", "In preparation", "Ready", "Development", "Test", "Completed");
    private static final Sql.Mapper<Project> PROJECT = rs -> new Project(rs.getInt("Id"), rs.getString("Key"),
            rs.getString("Name"), rs.getString("Description"), rs.getTimestamp("created_at").toInstant());
    private static final Sql.Mapper<Sprint> SPRINT = rs -> new Sprint(rs.getInt("Id"), rs.getString("Name"),
            rs.getObject("StartDate", LocalDate.class), rs.getObject("EndDate", LocalDate.class),
            rs.getString("State"), rs.getInt("ProjectId"));
    private static final Sql.Mapper<Story> STORY = rs -> new Story(rs.getInt("id"), rs.getString("name"),
            rs.getString("description"), rs.getString("status"), rs.getInt("project_id"),
            rs.getObject("sprint_id", Integer.class), rs.getObject("story_points", Integer.class));

    @Inject Sql db;
    @Inject SprintMessaging messaging;

    public List<Project> projects() { return db.query(PROJECTS + " ORDER BY \"Id\"", PROJECT); }

    public Project project(String key) {
        return one(db.query(PROJECTS + " WHERE \"Key\" = ?", PROJECT, key), "Project");
    }

    private Project lockProject(String key) {
        // Serialize API writes per project, including sprint transitions and assignments.
        return one(db.query(PROJECTS + " WHERE \"Key\" = ? FOR UPDATE", PROJECT, key), "Project");
    }

    public Project createProject(String key, String name, String description) {
        int id = db.insertId("""
                INSERT INTO "Projects" ("Key", "Name", "Description") VALUES (?, ?, ?) RETURNING "Id"
                """, key, name, description);
        return one(db.query(PROJECTS + " WHERE \"Id\" = ?", PROJECT, id), "Project");
    }

    public Project updateProject(String key, String name, String description) {
        lockProject(key);
        db.update("""
                UPDATE "Projects" SET "Name" = ?, "Description" = ? WHERE "Key" = ?
                """, name, description, key);
        return project(key);
    }

    public void deleteProject(String key) {
        lockProject(key);
        db.update("DELETE FROM \"Projects\" WHERE \"Key\" = ?", key);
    }

    public List<Sprint> sprints(String key) {
        return db.query(SPRINTS + " WHERE \"ProjectId\" = ? ORDER BY \"Id\"", SPRINT, project(key).id());
    }

    public Sprint sprint(String key, int id) { return sprint(project(key).id(), id); }

    private Sprint sprint(int projectId, int id) {
        return one(db.query(SPRINTS + " WHERE \"ProjectId\" = ? AND \"Id\" = ?", SPRINT, projectId, id), "Sprint");
    }

    public Sprint createSprint(String key, SprintRequest request) {
        int projectId = lockProject(key).id();
        int id = db.insertId("""
                INSERT INTO "Sprints" ("Name", "StartDate", "EndDate", "State", "ProjectId")
                VALUES (?, ?, ?, 'New', ?) RETURNING "Id"
                """, request.name(), request.startDate(), request.endDate(), projectId);
        return sprint(projectId, id);
    }

    public Sprint updateSprint(String key, int id, SprintRequest request) {
        int projectId = lockProject(key).id();
        sprint(projectId, id);
        db.update("""
                UPDATE "Sprints" SET "Name" = ?, "StartDate" = ?, "EndDate" = ? WHERE "ProjectId" = ? AND "Id" = ?
                """, request.name(), request.startDate(), request.endDate(), projectId, id);
        return sprint(projectId, id);
    }

    public Sprint changeSprintState(String key, int id, boolean activate) {
        int projectId = lockProject(key).id();
        Sprint sprint = sprint(projectId, id);
        String expected = activate ? "New" : "Active";
        String target = activate ? "Active" : "Closed";
        if (!expected.equals(sprint.state())) {
            throw ApiException.conflict("Only a " + expected + " sprint can be " + (activate ? "activated." : "closed."));
        }
        if (activate && db.exists("""
                SELECT EXISTS (SELECT 1 FROM "Sprints" WHERE "ProjectId" = ? AND "State" = 'Active')
                """, projectId)) {
            throw ApiException.conflict("This project already has an Active sprint.");
        }
        if (!activate && db.exists("""
                SELECT EXISTS (SELECT 1 FROM stories WHERE project_id = ? AND sprint_id = ? AND status <> 'Completed')
                """, projectId, id)) {
            throw ApiException.conflict("All stories in the sprint must be Completed before it can be closed.");
        }
        messaging.publish(id, projectId, expected, target);
        db.update("UPDATE \"Sprints\" SET \"State\" = ? WHERE \"ProjectId\" = ? AND \"Id\" = ?", target, projectId, id);
        return sprint(projectId, id);
    }

    public void deleteSprint(String key, int id) {
        int projectId = lockProject(key).id();
        sprint(projectId, id);
        db.update("DELETE FROM \"Sprints\" WHERE \"ProjectId\" = ? AND \"Id\" = ?", projectId, id);
    }

    public List<Story> stories(String key) {
        return db.query(STORIES + " WHERE project_id = ? ORDER BY id", STORY, project(key).id());
    }

    public List<Story> sprintStories(String key, int sprintId) {
        Sprint sprint = sprint(key, sprintId);
        return db.query(STORIES + " WHERE project_id = ? AND sprint_id = ? ORDER BY id", STORY, sprint.projectId(), sprintId);
    }

    public Story story(String key, int id) { return story(project(key).id(), id); }

    private Story story(int projectId, int id) {
        return one(db.query(STORIES + " WHERE project_id = ? AND id = ?", STORY, projectId, id), "Story");
    }

    private String prefixName(String key, String name) {
        String prefix = key + ": ";
        String prefixed = name.startsWith(prefix) ? name : prefix + name;
        if (prefixed.length() > 200) {
            throw ApiException.invalid("The story name must be at most 200 characters including the project key prefix.");
        }
        return prefixed;
    }

    public Story createStory(String key, StoryRequest request) {
        String name = prefixName(key, request.name());
        int projectId = lockProject(key).id();
        int id = db.insertId("""
                INSERT INTO stories (name, description, project_id, story_points) VALUES (?, ?, ?, ?) RETURNING id
                """, name, request.description(), projectId, request.storyPoints());
        return story(projectId, id);
    }

    public Story updateStory(String key, int id, StoryRequest request) {
        String name = prefixName(key, request.name());
        int projectId = lockProject(key).id();
        story(projectId, id);
        db.update("UPDATE stories SET name = ?, description = ?, story_points = ? WHERE project_id = ? AND id = ?",
                name, request.description(), request.storyPoints(), projectId, id);
        return story(projectId, id);
    }

    public Story changeStatus(String key, int id, String target) {
        int projectId = lockProject(key).id();
        Story story = story(projectId, id);
        int current = STATUSES.indexOf(story.status());
        if (current < 0 || current == STATUSES.size() - 1 || !STATUSES.get(current + 1).equals(target)) {
            throw ApiException.conflict("Cannot change story status from '" + story.status() + "' to '" + target + "'.");
        }
        int updated = db.update("UPDATE stories SET status = ? WHERE project_id = ? AND id = ? AND status = ?",
                target, projectId, id, story.status());
        if (updated != 1) {
            throw ApiException.conflict("The story's status changed concurrently.");
        }
        return story(projectId, id);
    }

    public Story assignSprint(String key, int id, Integer sprintId) {
        int projectId = lockProject(key).id();
        Story story = one(db.query(STORIES + " WHERE project_id = ? AND id = ? FOR UPDATE", STORY, projectId, id), "Story");
        if (Objects.equals(story.sprintId(), sprintId)) {
            return story;
        }
        if (story.sprintId() != null && sprintId != null) {
            throw ApiException.conflict("Unassign the story before assigning it to another sprint.");
        }
        int affectedId = story.sprintId() == null ? sprintId : story.sprintId();
        List<Sprint> sprints = db.query(SPRINTS + " WHERE \"ProjectId\" = ? AND \"Id\" = ?", SPRINT, projectId, affectedId);
        if (sprints.isEmpty()) {
            throw ApiException.invalid("The sprint must belong to the story's project.");
        }
        if ("Closed".equals(sprints.getFirst().state())) {
            throw ApiException.conflict("Stories cannot be assigned to or unassigned from a closed sprint.");
        }
        db.update("UPDATE stories SET sprint_id = ? WHERE project_id = ? AND id = ?", sprintId, projectId, id);
        return story(projectId, id);
    }

    public void deleteStory(String key, int id) {
        int projectId = lockProject(key).id();
        if (db.update("DELETE FROM stories WHERE project_id = ? AND id = ?", projectId, id) != 1) {
            throw ApiException.notFound("Story");
        }
    }

    private static <T> T one(List<T> rows, String resource) {
        if (rows.isEmpty()) {
            throw ApiException.notFound(resource);
        }
        return rows.getFirst();
    }
}
