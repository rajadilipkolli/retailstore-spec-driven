# UC-[NNN]: [Feature Title]

> Copy this template for each feature as `use-case-NNN-short-name.md`.
> Replace all `[bracketed text]` with your content.

---

**As a** [role/actor], **I want to** [capability] **so that** [business value/benefit].

**Status:** Pending
**Date:** [YYYY-MM-DD]

> A use case cannot be marked as **Implemented** unless all criteria in the `/implement-use-case` skill are fulfilled.

---

## Main Flow

[Describe the happy path from the user's perspective. Write in first person as if you are the user.]

- [I open / I navigate to...]
- [I see...]
- [I do X...]
- [The system responds with Y...]
- [Continue until completion]

---

## Business Rules

| ID | Rule |
|----|------|
| BR-01 | [Business rule — e.g., "All fields are mandatory"] |
| BR-02 | [Business rule — e.g., "Sold-out items are visible but cannot be selected"] |
| BR-03 | [Business rule — e.g., "Maximum 6 items per transaction"] |

---

## Acceptance Criteria

- [ ] [Criterion 1 — testable statement of expected behaviour]
- [ ] [Criterion 2 — edge case or validation check]
- [ ] [Criterion 3]

---

## Tests

> Write UI tests that verify the acceptance criteria above. See `architecture.md` § Testing for conventions.

- [ ] [Test class name — e.g., `BrowseMoviesTest`]
- [ ] [What each test covers — map to acceptance criteria and business rules]

---

## Navigation

Authenticated users reach use-case views through the shared navigation panel on `/home`. The panel links to Home, Product Catalog, Stock Tracking, Suppliers, Low-Stock Alerts, and Inventory Dashboard. Actions that modify data must be visible only to users with the required role, including `ADMIN` where specified.

## UI / Routes

[Describe layout or interaction requirements. Reference a mockup if available.]

- [Layout or component description]
- [Key interaction or state]

| Route | Access | Notes |
|-------|--------|-------|
| `[/path]` | [public/authenticated] | [Vaadin @Route] |
