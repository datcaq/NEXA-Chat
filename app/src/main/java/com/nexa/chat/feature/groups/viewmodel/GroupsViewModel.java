package com.nexa.chat.feature.groups.viewmodel;

import androidx.lifecycle.*;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import com.nexa.chat.feature.groups.model.GroupModels.*;
import com.nexa.chat.feature.groups.repository.*;
import java.util.*;

public final class GroupsViewModel extends ViewModel {
  public final MutableLiveData<Integer> changed = new MutableLiveData<>(0);
  private final SavedStateHandle saved;
  private final GroupRepository repository;
  private final PeopleDirectory directory;
  private final GroupsAccountScope scope;
  private final GroupsAccountScope.Registration closure;
  public boolean busy, hasNext;
  public String error = "";
  public int page;
  public List<Summary> groups = Collections.emptyList();
  public List<Person> people = Collections.emptyList();
  public List<Invitation> invitations = Collections.emptyList();
  public List<Member> members = Collections.emptyList();
  public Summary detail;
  private int generation;
  private Authority authority;
  private Approval approval;
  private final Map<String, String> memberNames = new HashMap<>();

  public enum Action { LEAVE, REMOVE, TRANSFER, INVITE }

  /** In-memory consent for this precise authority. Never restore it after process death. */
  public static final class Approval {
    public final Action action;
    public final UUID target;
    public final String label;
    private final UUID period, operation = UUID.randomUUID();
    private final Authority actor;

    private Approval(Action action, UUID target, String label, UUID period, Authority actor) {
      this.action = action;
      this.target = target;
      this.label = label;
      this.period = period;
      this.actor = actor;
    }
  }

  public Approval approval() { return approval; }

  public void cancel(Approval pending) {
    if (approval == pending) approval = null;
  }

  private boolean admitted() {
    return ensureScope() && detail != null && detail.conversation != null
        && Objects.equals(groupId(), detail.conversation.id) && authority != null
        && authority.matches(groupId(), scope.userId(), repository.lifecycleSession())
        && authority.role.equals(detail.myRole);
  }

  public boolean canDisplayDetail() {
    return detail != null && detail.conversation != null && ensureScope()
        && (repository.lifecycleSession() == null || admitted());
  }

  public void resumeManagement() {
    if (busy || !ensureScope() || repository.lifecycleSession() == null || groupId() == null) return;
    if ("detail".equals(screen()) || "invite".equals(screen()) || "outgoing".equals(screen()))
      open(groupId());
  }

  public String memberName(Member member) {
    return memberNames.getOrDefault(member.userId, member.userId);
  }

  // Optional decoration only. The directory cannot grant group membership or a management role.
  private void resolveMemberNames(int token, int directoryPage) {
    if (token != generation || !admitted() || !"detail".equals(screen()) || members.isEmpty()) return;
    try {
      directory.friends(directoryPage, new GroupRepository.Result<Page<Person>>() {
        public void failure(String code) {}
        public void success(Page<Person> page) {
          scope.dispatch(() -> {
            if (token != generation || !admitted() || !"detail".equals(screen()) || page == null
                || page.page != directoryPage || page.items == null) return;
            boolean changed = false;
            for (Person person : page.items) {
              if (person == null || !person.eligible || person.id == null || person.displayName == null
                  || person.displayName.trim().isEmpty() || !onRoster(person.id)) continue;
              memberNames.put(person.id, person.displayName);
              changed = true;
            }
            if (changed) notifyChange();
            if (page.hasNext && directoryPage < 99) resolveMemberNames(token, directoryPage + 1);
          });
        }
      });
    } catch (java.util.concurrent.RejectedExecutionException unavailable) {
      // The active roster and its own identifiers remain usable without a directory.
    }
  }

  private boolean onRoster(String id) {
    return members.stream().anyMatch(m -> m != null && "ACTIVE".equals(m.status) && id.equals(m.userId));
  }

  public boolean canInvite(Person person) {
    return "invite".equals(screen()) && owner() && person != null && person.eligible
        && people.contains(person) && canonical(person.id) != null
        && !scope.userId().toString().equals(person.id) && !onRoster(person.id);
  }

  public UUID qrPeriod(Invitation invite) {
    return !busy && "outgoing".equals(screen()) && invitations.contains(invite)
        && "PENDING".equals(invite.status) && Objects.equals(groupId(),invite.conversationId)
        && owner() ? authority.membershipPeriodId : null;
  }

  public boolean owner() { return admitted() && "OWNER".equals(authority.role); }

  public boolean canLeave() { return admitted() && "MEMBER".equals(authority.role); }

  public boolean canManage(Member target) {
    return owner() && target != null && members.contains(target) && "ACTIVE".equals(target.status)
        && "MEMBER".equals(target.role) && canonical(target.userId) != null
        && !scope.userId().toString().equals(target.userId);
  }

  private static UUID canonical(String value) {
    if (value == null) return null;
    try {
      var id = UUID.fromString(value);
      return id.toString().equals(value) ? id : null;
    } catch (IllegalArgumentException invalid) { return null; }
  }

  public void prepareLeave() {
    if (busy || !canLeave() || !"detail".equals(screen())) return;
    approval = new Approval(Action.LEAVE, scope.userId(), detail.conversation.title,
        authority.membershipPeriodId, authority);
    notifyChange();
  }

  public void prepareMember(Member target, Action action) {
    if (busy || !canManage(target) || !"detail".equals(screen())
        || (action != Action.REMOVE && action != Action.TRANSFER)) return;
    approval = null;
    busy = true;
    error = "";
    int token = ++generation;
    notifyChange();
    try {
      repository.period(groupId(), target.userId, result(token, value -> {
        if (value == null || value.periodId == null || !canManage(target)) {
          error = "HTTP_404";
          return;
        }
        String label = memberName(target);
        if (!label.equals(target.userId)) label += " (" + target.userId + ")";
        approval = new Approval(action, canonical(target.userId), label, value.periodId, authority);
      }));
    } catch (java.util.concurrent.RejectedExecutionException rejected) { admissionRejected(); }
  }

  public void prepareInvite(Person person) {
    if (busy || !canInvite(person)) return;
    approval = new Approval(Action.INVITE, canonical(person.id), person.displayName, null, authority);
    notifyChange();
  }

  public void confirm(Approval pending) {
    if (busy || pending == null || pending != approval || !admitted() || pending.actor != authority) return;
    approval = null;
    if (pending.action == Action.LEAVE ? !canLeave() : !owner()) return;
    busy = true;
    error = "";
    int token = ++generation;
    notifyChange();
    try {
      // Confirming from a dialog cannot authorize a new period or a role that changed meanwhile.
      repository.authority(groupId(), result(token, current -> {
        if (current == null || !current.matches(groupId(), scope.userId(), repository.lifecycleSession())
            || !current.role.equals(pending.actor.role)
            || !current.membershipPeriodId.equals(pending.actor.membershipPeriodId)) {
          clearDetail();
          error = "HTTP_404";
        }
      }, () -> {
        if (error.isEmpty()) commit(pending);
        else { repository.refreshInbox(); notifyChange(); }
      }));
    } catch (java.util.concurrent.RejectedExecutionException rejected) { admissionRejected(); }
  }

  private void commit(Approval pending) {
    if (!admitted() || authority != pending.actor || busy) return;
    busy = true;
    int token = ++generation;
    String id = groupId();
    GroupRepository.Result<Void> done = result(token, ignored -> {}, () -> {
      clearDetail();
      repository.refreshInbox();
      if (pending.action == Action.LEAVE) show("groups");
      else open(id);
    }, code -> {
      // An ambiguous outcome is resolved by refetch, never replayed as a fresh operation.
      clearDetail();
      saved.set("screen", "detail");
      if (!isAccessError(code)) repository.refreshInbox();
    });
    try {
      switch (pending.action) {
        case LEAVE: repository.leave(id, pending.period, done); break;
        case TRANSFER: repository.transfer(id, pending.operation, new Transfer(pending.target, pending.period), done); break;
        case REMOVE: repository.remove(id, pending.target, pending.period, done); break;
        case INVITE:
          repository.invite(id, new Invite(pending.target), result(token, replies -> {
            if (replies == null || replies.size() != 1 || replies.get(0) == null
                || !id.equals(replies.get(0).conversationId)
                || !pending.target.toString().equals(replies.get(0).inviteeUserId)
                || !"PENDING".equals(replies.get(0).status)) error = "HTTP_409";
          }, () -> {
            if (error.isEmpty()) show("outgoing");
            else notifyChange();
          }));
          break;
      }
    } catch (java.util.concurrent.RejectedExecutionException rejected) { admissionRejected(); }
  }

  private void clearDetail() {
    memberNames.clear();
    authority = null;
    approval = null;
    detail = null;
    members = Collections.emptyList();
    people = Collections.emptyList();
    invitations = Collections.emptyList();
    groups = Collections.emptyList();
    groupsLoaded = false;
    refreshGroups = true;
    hasNext = false;
    requestedPage = page = 0;
  }

  public void retired() {
    if (!ensureScope()) return;
    generation++;
    busy = false;
    clearDetail();
    saved.remove("group");
    repository.refreshInbox();
    show("groups");
  }
  private boolean createFailed;
  private boolean disposed;
  private boolean initialLoadStarted;
  private boolean groupsLoaded;
  private boolean refreshGroups;
  private int requestedPage;

  public GroupsViewModel(
      SavedStateHandle saved,
      GroupRepository repository,
      PeopleDirectory directory,
      GroupsAccountScope scope) {
    this.saved = saved;
    this.repository = repository;
    this.directory = directory;
    this.scope = scope;
    if (!scope.userId().toString().equals(saved.get("scope.user"))
        || !scope.epoch().toString().equals(saved.get("scope.epoch"))) clearSavedAccount();
    saved.set("scope.user", scope.userId().toString());
    saved.set("scope.epoch", scope.epoch().toString());
    closure = scope.onClosed(this::invalidate);
  }

  public String screen() {
    if (!ownsSavedAccount()) return "groups";
    return saved.get("screen") == null ? "groups" : saved.get("screen");
  }

  public String name() {
    if (!ownsSavedAccount()) return "";
    String v = saved.get("name");
    return v == null ? "" : v;
  }

  public String query() {
    if (!ownsSavedAccount()) return "";
    String v = saved.get("query");
    return v == null ? "" : v;
  }

  public String groupId() {
    if (!ownsSavedAccount()) return null;
    return saved.get("group");
  }

  public void name(String value) {
    if (!ensureScope() || busy || hasPendingCreate()) return;
    if (!name().equals(value)) {
      saved.set("name", value);
      saved.set("key", null);
    }
  }

  public ArrayList<Person> selected() {
    if (!ownsSavedAccount()) return new ArrayList<>();
    ArrayList<Person> list = saved.get("selected");
    return list == null ? new ArrayList<>() : new ArrayList<>(list);
  }

  public boolean isSelected(String id) {
    return selected().stream().anyMatch(p -> p.id.equals(id));
  }

  public boolean toggle(Person person) {
    if (!ensureScope()
        || busy
        || hasPendingCreate()
        || person == null
        || person.id == null
        || !person.eligible
        || person.id.equals(scope.userId().toString())) return false;
    ArrayList<Person> list = selected();
    if (!list.removeIf(p -> p.id.equals(person.id))) {
      if (list.size() >= 100) {
        error = "BATCH_LIMIT";
        notifyChange();
        return false;
      }
      list.add(person);
    }
    saved.set("selected", list);
    saved.set("key", null);
    notifyChange();
    return true;
  }

  public void show(String screen) {
    if (!ensureScope() || busy) return;
    if ("invite".equals(screen) && !owner()) return;
    approval = null;
    // A new visit starts with eligible friends. Rotation restores the existing search.
    if ("create".equals(screen) && !"create".equals(screen()) && !hasPendingCreate()) {
      saved.set("query", "");
    }
    saved.set("screen", screen);
    page = 0;
    error = "";
    people = Collections.emptyList();
    invitations = Collections.emptyList();
    memberNames.clear();
    if (!"invite".equals(screen)) members = Collections.emptyList();
    hasNext = false;
    if ("groups".equals(screen)) {
      page = groupsPage();
      hasNext = groupsLoaded && Boolean.TRUE.equals(saved.get("groups.hasNext"));
      if (!groupsLoaded || refreshGroups) load(page);
      else notifyChange();
    } else if ("create".equals(screen) && hasPendingCreate()) {
      error = "CREATE_PENDING";
      notifyChange();
    } else {
      load(0);
    }
  }

  private int groupsPage() {
    Integer value = saved.get("groups.page");
    return value == null ? 0 : value;
  }

  public void rememberListScroll(int position, int offset) {
    if (!ensureScope() || !screen().equals("groups") || position < 0) return;
    saved.set("groups.position", position);
    saved.set("groups.offset", offset);
  }

  public int listScrollPosition() {
    Integer value = saved.get("groups.position");
    return ownsSavedAccount() && value != null ? value : 0;
  }

  public int listScrollOffset() {
    Integer value = saved.get("groups.offset");
    return ownsSavedAccount() && value != null ? value : 0;
  }

  public void search(String phone) {
    if (!ensureScope() || busy || hasPendingCreate()) return;
    people = Collections.emptyList();
    saved.set("query", phone.trim());
    saved.set("screen", "create");
    load(0);
  }

  public void friends() {
    if (!ensureScope() || busy || hasPendingCreate()) return;
    people = Collections.emptyList();
    saved.set("query", "");
    load(0);
  }

  public void retry() {
    if (!ensureScope()) return;
    if (createFailed || ("create".equals(screen()) && hasPendingCreate())) create();
    else load(requestedPage);
  }

  public void open(String id) {
    if (!ensureScope() || busy) return;
    authority = null;
    approval = null;
    saved.set("group", id);
    saved.set("screen", "detail");
    memberNames.clear();
    people = Collections.emptyList();
    invitations = Collections.emptyList();
    detail = null;
    members = Collections.emptyList();
    page = 0;
    hasNext = false;
    load(0);
  }

  public void load(int requestedPage) {
    if (!ensureScope() || busy || requestedPage < 0) return;
    initialLoadStarted = true;
    approval = null;
    this.requestedPage = requestedPage;
    busy = true;
    error = "";
    createFailed = false;
    int token = ++generation;
    notifyChange();
    try {
      switch (screen()) {
        case "invite":
          if (!owner()) {
            busy = false;
            open(groupId());
            return;
          }
          directory.friends(requestedPage, result(token, v -> {
            people = v.items;
            page = v.page;
            hasNext = v.hasNext;
          }));
          break;
        case "create":
          GroupRepository.Result<Page<Person>> callback =
              result(
                  token,
                  v -> {
                    people = v.items;
                    page = v.page;
                    hasNext = v.hasNext;
                  });
          if (query().isEmpty()) directory.friends(requestedPage, callback);
          else directory.searchPhone(query(), requestedPage, callback);
          break;
        case "incoming":
          repository.invitations(
              requestedPage,
              result(
                  token,
                  v -> {
                    invitations = v.items;
                    page = v.page;
                    hasNext = v.hasNext;
                  }));
          break;
        case "members":
          repository.members(
              groupId(),
              requestedPage,
              result(
                  token,
                  v -> {
                    members = v.items;
                    page = v.page;
                    hasNext = v.hasNext;
                  }));
          break;
        case "outgoing":
          repository.outgoing(
              groupId(),
              requestedPage,
              result(
                  token,
                  v -> {
                    invitations = v.items;
                    page = v.page;
                    hasNext = v.hasNext;
                  }));
          break;
        case "detail":
          if (detail == null) {
            repository.details(groupId(), result(token, v -> detail = v, () -> load(0)));
          } else if (repository.lifecycleSession() != null && authority == null) {
            repository.authority(groupId(), result(token, v -> {
              if (v == null || !v.matches(groupId(), scope.userId(), repository.lifecycleSession())
                  || !v.role.equals(detail.myRole) || detail.conversation == null
                  || !groupId().equals(detail.conversation.id)) {
                clearDetail();
                error = "HTTP_404";
              } else authority = v;
            }, () -> {
              if (error.isEmpty()) load(requestedPage);
              else { repository.refreshInbox(); notifyChange(); }
            }));
          } else {
            repository.members(
                groupId(),
                requestedPage,
                result(
                    token,
                    v -> {
                      memberNames.clear();
                      members = v.items;
                      page = v.page;
                      hasNext = v.hasNext;
                      if (authority != null) resolveMemberNames(token, 0);
                    }));
          }
          break;
        default:
          repository.groups(
              requestedPage,
              result(
                  token,
                  v -> {
                    if (v.page != groupsPage()) {
                      saved.remove("groups.position");
                      saved.remove("groups.offset");
                    }
                    groups = v.items;
                    page = v.page;
                    hasNext = v.hasNext;
                    saved.set("groups.page", v.page);
                    saved.set("groups.hasNext", v.hasNext);
                    groupsLoaded = true;
                    refreshGroups = false;
                  }));
      }
    } catch (java.util.concurrent.RejectedExecutionException rejected) {
      admissionRejected();
    }
  }

  /** Opening while CHECKING must defer, not permanently lose, the first authorized load. */
  public void ensureInitialLoad() {
    if (initialLoadStarted || !ensureScope()) return;
    if ("create".equals(screen()) && hasPendingCreate()) {
      initialLoadStarted = true;
      error = "CREATE_PENDING";
      notifyChange();
    } else {
      load("groups".equals(screen()) ? groupsPage() : 0);
    }
  }

  public boolean hasPendingCreate() {
    return ownsSavedAccount() && saved.get("create.title") != null;
  }

  public String createTitle() {
    if (hasPendingCreate()) return saved.get("create.title");
    String value = name();
    int start = 0;
    int end = value.length();
    while (start < end && Character.isWhitespace(value.charAt(start))) start++;
    while (end > start && Character.isWhitespace(value.charAt(end - 1))) end--;
    return value.substring(start, end);
  }

  public void create() {
    if (!ensureScope() || busy) return;
    boolean pending = hasPendingCreate();
    String title = createTitle();
    if (title.isEmpty() || title.length() > 120) {
      error = "INVALID_NAME";
      notifyChange();
      return;
    }
    ArrayList<String> ids = saved.get("create.ids");
    if (!pending) {
      LinkedHashSet<String> unique = new LinkedHashSet<>();
      for (Person person : selected()) {
        if (person == null
            || person.id == null
            || person.id.isEmpty()
            || !person.eligible
            || person.id.equals(scope.userId().toString())
            || !unique.add(person.id)) {
          error = "INVALID_INVITEES";
          notifyChange();
          return;
        }
      }
      if (unique.size() > 100) {
        error = "BATCH_LIMIT";
        notifyChange();
        return;
      }
      ids = new ArrayList<>(unique);
      saved.set("create.title", title);
      saved.set("create.ids", ids);
    }
    String key = saved.get("key");
    if (key == null) {
      key = UUID.randomUUID().toString();
      saved.set("key", key);
    }
    busy = true;
    error = "";
    createFailed = true;
    int token = ++generation;
    notifyChange();
    try {
      repository.create(
          key,
          new Create(title, new ArrayList<>(ids)),
          result(
              token,
              v -> {
                createFailed = false;
                authority = null;
                detail = v.group;
                saved.set("group", v.group.conversation.id);
                saved.set("screen", "detail");
                saved.set("selected", new ArrayList<Person>());
                saved.set("name", "");
                saved.set("key", null);
                clearPendingCreate();
                refreshGroups = true;
                members = Collections.emptyList();
                page = 0;
                hasNext = false;
              },
              () -> load(0),
              code -> {
                if (isCreateValidationError(code)) {
                  createFailed = false;
                  clearPendingCreate();
                  saved.remove("key");
                }
              }));
    } catch (java.util.concurrent.RejectedExecutionException rejected) {
      if (!pending) clearPendingCreate();
      admissionRejected();
    }
  }

  private static boolean isCreateValidationError(String code) {
    return "HTTP_400".equals(code) || "HTTP_422".equals(code);
  }

  private void clearPendingCreate() {
    saved.remove("create.title");
    saved.remove("create.ids");
  }

  public void respond(Invitation invitation, boolean accept) {
    if (!ensureScope() || busy) return;
    busy = true;
    error = "";
    int token = ++generation;
    notifyChange();
    try {
      repository.respond(
          invitation.id,
          accept,
          result(
              token,
              v -> {
                invitations = new ArrayList<>(invitations);
                invitations.removeIf(i -> i.id.equals(v.id));
                if (accept) {
                  refreshGroups = true;
                  repository.refreshInbox();
                }
              }, null, code -> {
                if ("HTTP_409".equals(code)) {
                  invitations = Collections.emptyList();
                  refreshGroups = true;
                  repository.refreshInbox();
                }
              }));
    } catch (java.util.concurrent.RejectedExecutionException rejected) {
      admissionRejected();
    }
  }

  private void admissionRejected() {
    scope.diagnostics().record("VIEWMODEL_REQUEST_REJECTED", null);
    if (!ensureScope()) return;
    busy = false;
    error = "REQUEST_CAPACITY";
    notifyChange();
  }

  private interface Apply<T> {
    void accept(T value);
  }

  private <T> GroupRepository.Result<T> result(int token, Apply<T> apply) {
    return result(token, apply, null, null);
  }

  private <T> GroupRepository.Result<T> result(int token, Apply<T> apply, Runnable next) {
    return result(token, apply, next, null);
  }

  private <T> GroupRepository.Result<T> result(
      int token, Apply<T> apply, Runnable next, Apply<String> onFailure) {
    return new GroupRepository.Result<T>() {
      public void success(T value) {
        scope.dispatch(
            () -> {
              if (token != generation || !ownsSavedAccount()) return;
              apply.accept(value);
              busy = false;
              if (next == null) notifyChange();
              else next.run();
            });
      }

      public void failure(String code) {
        scope.dispatch(
            () -> {
              if (token != generation || !ownsSavedAccount()) return;
              busy = false;
              if (onFailure != null) onFailure.accept(code);
              if (isAccessError(code)) {
                if (repository.lifecycleSession() != null && ("detail".equals(screen())
                    || "invite".equals(screen()) || "members".equals(screen()) || "outgoing".equals(screen()))) {
                  clearDetail();
                  saved.set("screen", "detail");
                  repository.refreshInbox();
                }
                String screen = screen();
                if ("groups".equals(screen) || "detail".equals(screen)) {
                  groups = Collections.emptyList();
                  groupsLoaded = false;
                  hasNext = false;
                }
                if ("detail".equals(screen)) {
                  detail = null;
                  members = Collections.emptyList();
                  page = 0;
                  requestedPage = 0;
                }
              }
              error = code;
              notifyChange();
            });
      }
    };
  }

  private static boolean isAccessError(String code) {
    return "HTTP_401".equals(code) || "HTTP_403".equals(code) || "HTTP_404".equals(code);
  }

  private void notifyChange() {
    changed.setValue(changed.getValue() == null ? 1 : changed.getValue() + 1);
  }

  private boolean ensureScope() {
    if (disposed) return false;
    if (scope.hasAccess()) return ownsSavedAccount();
    if (!scope.isCurrent()) scope.close();
    return false;
  }

  private boolean ownsSavedAccount() {
    return scope.isCurrent() && matchesSavedOwner();
  }

  private boolean matchesSavedOwner() {
    return scope.userId().toString().equals(saved.get("scope.user"))
        && scope.epoch().toString().equals(saved.get("scope.epoch"));
  }

  private void clearSavedAccount() {
    for (String key :
        Arrays.asList(
            "scope.user",
            "scope.epoch",
            "screen",
            "name",
            "query",
            "selected",
            "key",
            "group",
            "create.title",
            "create.ids",
            "groups.page",
            "groups.hasNext",
            "groups.position",
            "groups.offset")) saved.remove(key);
  }

  private void invalidate() {
    generation++;
    if (matchesSavedOwner()) clearSavedAccount();
    busy = false;
    hasNext = false;
    page = 0;
    createFailed = false;
    groupsLoaded = false;
    refreshGroups = false;
    groups = Collections.emptyList();
    people = Collections.emptyList();
    invitations = Collections.emptyList();
    members = Collections.emptyList();
    detail = null;
    memberNames.clear();
    authority = null;
    approval = null;
    error = "SCOPE_EXPIRED";
    notifyChange();
  }

  @Override
  protected void onCleared() {
    disposed = true;
    generation++;
    closure.close();
  }
}
