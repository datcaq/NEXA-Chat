package com.nexa.chat.feature.groups.ui;

import android.os.Bundle;
import android.text.*;
import android.view.*;
import android.widget.*;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.*;
import androidx.recyclerview.widget.*;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.nexa.chat.R;
import com.nexa.chat.feature.groups.GroupsIntegration;
import com.nexa.chat.feature.groups.adapter.GroupRowsAdapter;
import com.nexa.chat.feature.groups.model.GroupModels.*;
import com.nexa.chat.feature.groups.viewmodel.GroupsViewModel;
import com.nexa.chat.feature.groups.viewmodel.GroupsViewModel.Action;
import com.nexa.chat.feature.groups.viewmodel.GroupsViewModel.Approval;
import java.util.*;

public class GroupsActivity extends AppCompatActivity {
  private GroupsViewModel vm;
  private GroupsIntegration.Dependencies dependencies;
  private LinearLayout controls, pages;
  private TextView status;
  private View progress;
  private GroupRowsAdapter adapter;
  private LinearLayoutManager listLayout;
  private boolean restoreListScroll = true;
  private String renderedScreen;
  private com.nexa.chat.feature.groups.GroupsAccountScope.Registration scopeClosure;
  private com.nexa.chat.feature.groups.GroupsAccountScope.Registration scopeAccess;
  private androidx.appcompat.app.AlertDialog activeDialog;

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    setContentView(R.layout.groups_activity);
    androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(
        findViewById(R.id.groups_root),
        (view, insets) -> {
          androidx.core.graphics.Insets bars =
              insets.getInsets(
                  androidx.core.view.WindowInsetsCompat.Type.systemBars()
                      | androidx.core.view.WindowInsetsCompat.Type.ime());
          view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
          return insets;
        });
    controls = findViewById(R.id.groups_controls);
    pages = findViewById(R.id.groups_pages);
    status = findViewById(R.id.groups_status);
    progress = findViewById(R.id.groups_progress);
    MaterialToolbar toolbar = findViewById(R.id.groups_toolbar);
    toolbar.setTitle(R.string.groups_title);
    toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material);
    toolbar.setNavigationContentDescription(R.string.groups_cancel);
    toolbar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
    dependencies = GroupsIntegration.get();
    if (dependencies == null || !dependencies.scope.isCurrent()) {
      progress.setVisibility(View.GONE);
      status.setText(R.string.groups_setup);
      return;
    }
    vm =
        new ViewModelProvider(
                this,
                new AbstractSavedStateViewModelFactory(this, state) {
                  @NonNull
                  @Override
                  protected <T extends ViewModel> T create(
                      @NonNull String key,
                      @NonNull Class<T> type,
                      @NonNull SavedStateHandle handle) {
                    return type.cast(
                        new GroupsViewModel(
                            handle, dependencies.groups, dependencies.people, dependencies.scope));
                  }
                })
            .get(GroupsViewModel.class);
    RecyclerView list = findViewById(R.id.groups_list);
    listLayout = new LinearLayoutManager(this);
    list.setLayoutManager(listLayout);
    adapter = new GroupRowsAdapter();
    list.setAdapter(adapter);
    getOnBackPressedDispatcher()
        .addCallback(
            this,
            new androidx.activity.OnBackPressedCallback(true) {
              @Override
              public void handleOnBackPressed() {
                if (!dependencies.scope.hasAccess() || vm.screen().equals("groups")) finish();
                else navigateBack();
              }
            });
    scopeClosure =
        dependencies.scope.onClosed(
            () -> {
              dismissDialog();
              controls.removeAllViews();
              pages.removeAllViews();
              adapter.submitList(Collections.emptyList());
              status.setText(R.string.groups_session_ended);
              finish();
            });
    // Select the initial screen before the list can start a competing load.
    if (state == null && getIntent().getBooleanExtra("openCreate", false)
        && dependencies.scope.hasAccess()) vm.show("create");
    if (state == null && dependencies.groups.lifecycleSession() != null
        && getIntent().hasExtra("manageGroup")
        && dependencies.scope.epoch().toString().equals(getIntent().getStringExtra("manageEpoch"))) {
      vm.open(getIntent().getStringExtra("manageGroup"));
    }
    vm.changed.observe(this, v -> render());
    scopeAccess =
        dependencies.scope.onAccessChanged(
            () -> {
              vm.ensureInitialLoad();
              render();
            });
    vm.ensureInitialLoad();
  }

  private void navigateBack() {
    if ("outgoing".equals(vm.screen()) || "members".equals(vm.screen()) || "invite".equals(vm.screen()))
      vm.open(vm.groupId());
    else vm.show("groups");
  }

  private void rememberListScroll() {
    if (vm == null || !vm.screen().equals("groups")) return;
    int position = listLayout.findFirstVisibleItemPosition();
    View first = listLayout.findViewByPosition(position);
    if (first != null) {
      RecyclerView list = findViewById(R.id.groups_list);
      vm.rememberListScroll(position, listLayout.getDecoratedTop(first) - list.getPaddingTop());
    }
  }

  @Override
  protected void onSaveInstanceState(@NonNull Bundle outState) {
    rememberListScroll();
    super.onSaveInstanceState(outState);
  }

  private GroupCode code;
  private void showCode(Invitation invite) {
    UUID period=vm.qrPeriod(invite);
    if(period==null || !dependencies.projections.live()) return;
    if(code!=null) code.dismiss();
    code=new GroupCode(this,dependencies.projections,UUID.fromString(invite.conversationId),
        UUID.fromString(invite.id),period,()->period.equals(vm.qrPeriod(invite))
          && dependencies.scope.hasAccess() && !isFinishing() && !isDestroyed(),
        ()->vm.open(invite.conversationId));
    code.show();
  }

  @Override protected void onPause() {
    if(code!=null) code.dismiss();
    code=null;
    super.onPause();
  }

  private void render() {
    if(code!=null && !code.current()) code.dismiss();
    if (!dependencies.scope.isCurrent()) return;
    boolean available = dependencies.scope.hasAccess();
    controls.setVisibility(available ? View.VISIBLE : View.GONE);
    pages.setVisibility(available ? View.VISIBLE : View.GONE);
    findViewById(R.id.groups_list).setVisibility(available ? View.VISIBLE : View.GONE);
    if (!available) {
      dismissDialog();
      progress.setVisibility(View.VISIBLE);
      status.setText(R.string.groups_session_checking);
      return;
    }
    controls.removeAllViews();
    pages.removeAllViews();
    if (vm.busy) dismissDialog();
    progress.setVisibility(vm.busy ? View.VISIBLE : View.GONE);
    ((MaterialToolbar) findViewById(R.id.groups_toolbar))
        .setTitle(
            vm.screen().equals("invite") ? R.string.group_manage_invite
                : vm.screen().equals("create") ? R.string.groups_create
                : vm.screen().equals("detail")
                    ? R.string.groups_detail
                    : vm.screen().equals("members")
                        ? R.string.groups_members
                        : vm.screen().equals("incoming")
                            ? R.string.groups_incoming
                            : vm.screen().equals("outgoing")
                                ? R.string.groups_pending
                                : R.string.groups_title);
    status.setText(vm.busy ? getString(R.string.groups_loading) : "");
    if ("create".equals(renderedScreen) && "detail".equals(vm.screen()))
      status.setText(R.string.groups_success);
    if ("groups".equals(vm.screen()) && !"groups".equals(renderedScreen)) restoreListScroll = true;
    renderedScreen = vm.screen();
    if (!vm.error.isEmpty()) {
      status.setText(errorMessage());
      if (!vm.error.equals("INVALID_NAME")
          && !vm.error.equals("INVALID_INVITEES")
          && !vm.error.equals("BATCH_LIMIT")) button(controls, R.string.groups_retry, vm::retry);
    }
    List<GroupRowsAdapter.Row> rows = new ArrayList<>();
    switch (vm.screen()) {
      case "create":
        avatar("");
        TextInputEditText name = input(R.string.groups_name, vm.name());
        boolean frozen = vm.hasPendingCreate();
        name.setEnabled(!vm.busy && !frozen);
        name.setId(R.id.groups_name_input);
        name.setFilters(new InputFilter[] {new InputFilter.LengthFilter(120)});
        name.addTextChangedListener(
            new TextWatcher() {
              public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

              public void onTextChanged(CharSequence s, int start, int before, int count) {
                vm.name(s.toString());
              }

              public void afterTextChanged(Editable e) {}
            });
        TextInputEditText phone = input(R.string.groups_phone, vm.query());
        phone.setInputType(android.text.InputType.TYPE_CLASS_PHONE);
        phone.setId(R.id.groups_phone_input);
        phone.setEnabled(!vm.busy && !frozen);
        button(controls, R.string.groups_search, () -> vm.search(phone.getText().toString()))
            .setEnabled(!vm.busy && !frozen);
        button(controls, R.string.groups_friends, vm::friends).setEnabled(!vm.busy && !frozen);
        MaterialButton selected =
            button(
                controls,
                R.string.groups_review,
                () ->
                    showDialog(
                        new MaterialAlertDialogBuilder(this)
                            .setTitle(getString(R.string.groups_review, vm.selected().size()))
                            .setMessage(
                                vm.selected().isEmpty()
                                    ? getString(R.string.groups_selected_empty)
                                    : vm.selected().stream()
                                        .map(p -> p.displayName)
                                        .collect(java.util.stream.Collectors.joining("\n")))
                            .setPositiveButton(android.R.string.ok, null)));
        selected.setText(getString(R.string.groups_review, vm.selected().size()));
        if (!frozen)
          button(
              controls,
              R.string.groups_submit,
              () ->
                  showDialog(
                      new MaterialAlertDialogBuilder(this)
                          .setTitle(R.string.groups_confirm_title)
                          .setMessage(
                              getString(
                                  R.string.groups_confirm, vm.createTitle(), vm.selected().size()))
                          .setNegativeButton(android.R.string.cancel, null)
                          .setPositiveButton(R.string.groups_submit, (d, w) -> vm.create())));
        for (Person p : vm.people) {
          boolean eligible = p.eligible && !p.id.equals(dependencies.scope.userId().toString());
          String label =
              p.displayName + (p.publicIdentifier == null ? "" : "\n" + p.publicIdentifier);
          rows.add(
              new GroupRowsAdapter.Row(
                  p.id,
                  label,
                  getString(
                      eligible
                          ? (vm.isSelected(p.id)
                              ? R.string.groups_unselect
                              : R.string.groups_select)
                          : R.string.groups_ineligible),
                  eligible && !vm.busy && !frozen ? () -> vm.toggle(p) : null));
        }
        break;
      case "invite":
        if (vm.owner()) {
          for (Person person : vm.people) {
            if (!vm.canInvite(person)) continue;
            String label = person.displayName == null || person.displayName.trim().isEmpty()
                ? person.id : person.displayName;
            rows.add(new GroupRowsAdapter.Row(person.id, label, getString(R.string.group_manage_invite),
                vm.busy ? null : () -> vm.prepareInvite(person)));
          }
        }
        break;
      case "detail":
        if (vm.canDisplayDetail()) {
          avatar(vm.detail.conversation.title);
          text(vm.detail.conversation.title);
          text(getString(R.string.groups_count, vm.detail.memberCount));
          if (vm.detail.myRole != null && !vm.detail.myRole.isEmpty())
            text(getString(R.string.groups_my_role, role(vm.detail.myRole)));
          if ("OWNER".equals(vm.detail.myRole))
            button(controls, R.string.groups_pending, () -> vm.show("outgoing"));
          if (vm.owner()) {
            button(controls, R.string.group_manage_invite, () -> vm.show("invite"));
            text(getString(R.string.group_manage_owner_hint));
          } else if (vm.canLeave()) {
            button(controls, R.string.group_manage_leave, vm::prepareLeave);
          }
          button(
              controls,
              R.string.groups_chat,
              () -> {
                if (dependencies.chat == null)
                  Toast.makeText(this, R.string.groups_chat_missing, Toast.LENGTH_LONG).show();
                else
                  dependencies.scope.dispatch(
                      () -> {
                        if (!isFinishing() && !isDestroyed() && vm.groupId() != null)
                          dependencies.chat.open(this, vm.groupId());
                      });
              });
          if (dependencies.groups.lifecycleSession() == null) text(getString(R.string.groups_members));
        }
        appendMembers(rows);
        break;
      case "incoming":
      case "outgoing":
        for (Invitation i : vm.invitations) {
          String label =
              getString(R.string.groups_invitee, i.inviteeUserId)
                  + "\n"
                  + i.conversationId
                  + " • "
                  + getString(invitationStatus(i.status));
          if (vm.screen().equals("incoming") && "PENDING".equals(i.status))
            rows.add(
                new GroupRowsAdapter.Row(
                    i.id,
                    label,
                    getString(R.string.groups_accept),
                    vm.busy ? null : () -> vm.respond(i, true),
                    getString(R.string.groups_reject),
                    vm.busy ? null : () -> vm.respond(i, false)));
          else if (dependencies.projections != null && vm.qrPeriod(i) != null)
            rows.add(new GroupRowsAdapter.Row(i.id,label,getString(R.string.v4_qr),()->showCode(i)));
          else rows.add(new GroupRowsAdapter.Row(i.id, label, "", null));
        }
        break;
      case "members":
        appendMembers(rows);
        break;
      default:
        button(
            controls,
            R.string.groups_create,
            () -> {
              rememberListScroll();
              vm.show("create");
            });
        button(
            controls,
            R.string.groups_incoming,
            () -> {
              rememberListScroll();
              vm.show("incoming");
            });
        if (!vm.busy && vm.error.isEmpty() && vm.groups.isEmpty())
          status.setText(R.string.nav_empty);
        for (Summary g : vm.groups)
          rows.add(
              new GroupRowsAdapter.Row(
                  g.conversation.id,
                  summaryLabel(g),
                  getString(R.string.groups_detail),
                  vm.busy
                      ? null
                      : () -> {
                        rememberListScroll();
                        vm.open(g.conversation.id);
                      }));
    }
    if (!vm.screen().equals("groups") && dependencies.groups.lifecycleSession() == null)
      button(controls, R.string.groups_cancel, this::navigateBack);
    // Keep a scrollable roster on short and landscape windows, even at large font scales.
    var panel = (View) controls.getParent();
    var params = (LinearLayout.LayoutParams) panel.getLayoutParams();
    boolean split = dependencies.groups.lifecycleSession() != null
        && "detail".equals(vm.screen()) && !rows.isEmpty();
    int wanted = split ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT;
    if (params.height != wanted) {
      params.height = wanted;
      params.weight = split ? 1 : 0;
      panel.setLayoutParams(params);
    }
    if (vm.approval() != null && !vm.busy && activeDialog == null) confirm(vm.approval());
    adapter.submitList(
        rows,
        () -> {
          if (restoreListScroll
              && "groups".equals(vm.screen())
              && !vm.busy
              && !rows.isEmpty()
              && dependencies.scope.hasAccess()) {
            listLayout.scrollToPositionWithOffset(
                Math.min(vm.listScrollPosition(), rows.size() - 1), vm.listScrollOffset());
            restoreListScroll = false;
          }
        });
    if (rows.isEmpty() && !vm.screen().equals("detail") && !vm.busy && vm.error.isEmpty())
      status.setText(
          "groups".equals(vm.screen()) ? R.string.groups_no_groups : R.string.groups_empty);
    if (!"create".equals(vm.screen()) || !vm.hasPendingCreate()) {
      if (vm.page > 0) button(pages, R.string.groups_prev, () -> pageTo(vm.page - 1));
      if (vm.hasNext) button(pages, R.string.groups_next, () -> pageTo(vm.page + 1));
    }
  }

  private void pageTo(int page) {
    if ("groups".equals(vm.screen())) restoreListScroll = true;
    vm.load(page);
  }

  private String role(String value) {
    if ("OWNER".equals(value)) return getString(R.string.chat_owner);
    if ("MEMBER".equals(value)) return getString(R.string.chat_member);
    return getString(R.string.groups_ineligible);
  }

  private void appendMembers(List<GroupRowsAdapter.Row> rows) {
    for (Member m : vm.members) {
      if (m == null || m.userId == null || !"ACTIVE".equals(m.status)) continue;
      String who = dependencies.scope.userId().toString().equals(m.userId)
          ? getString(R.string.messaging_you) : vm.memberName(m);
      String label = getString(R.string.groups_member, who, role(m.role));
      if (vm.canManage(m)) {
        rows.add(new GroupRowsAdapter.Row(m.userId, label, getString(R.string.group_manage_transfer),
            vm.busy ? null : () -> vm.prepareMember(m, Action.TRANSFER),
            getString(R.string.group_manage_remove),
            vm.busy ? null : () -> vm.prepareMember(m, Action.REMOVE)));
      } else rows.add(new GroupRowsAdapter.Row(m.userId, label, "", null));
    }
  }

  private void confirm(Approval pending) {
    int action, detail;
    switch (pending.action) {
      case LEAVE:
        action = R.string.group_manage_leave;
        detail = R.string.group_manage_leave_confirm;
        break;
      case TRANSFER:
        action = R.string.group_manage_transfer;
        detail = R.string.group_manage_transfer_confirm;
        break;
      case REMOVE:
        action = R.string.group_manage_remove;
        detail = R.string.group_manage_remove_confirm;
        break;
      default:
        action = R.string.group_manage_invite;
        detail = R.string.group_manage_invite_confirm;
    }
    String target = pending.label == null || pending.label.trim().isEmpty()
        ? pending.target.toString() : pending.label;
    showDialog(new MaterialAlertDialogBuilder(this)
        .setTitle(action).setMessage(getString(detail, target))
        .setNegativeButton(android.R.string.cancel, (d, w) -> vm.cancel(pending))
        .setOnCancelListener(d -> vm.cancel(pending))
        .setPositiveButton(action, (d, w) -> vm.confirm(pending)));
  }

  public void retireGroup(String id) {
    if (vm == null || !Objects.equals(id, vm.groupId()) || !dependencies.scope.hasAccess()) return;
    dismissDialog();
    adapter.submitList(Collections.emptyList());
    vm.retired();
  }

  private void avatar(String title) {
    TextView avatar = new TextView(this);
    avatar.setText(title.isEmpty() ? "N" : title.substring(0, title.offsetByCodePoints(0, 1)));
    avatar.setTextColor(android.graphics.Color.WHITE);
    avatar.setTextSize(24);
    avatar.setGravity(Gravity.CENTER);
    avatar.setBackgroundResource(R.drawable.groups_avatar);
    avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(48), dp(48));
    params.gravity = Gravity.CENTER_HORIZONTAL;
    params.bottomMargin = dp(8);
    controls.addView(avatar, params);
  }

  private String summaryLabel(Summary group) {
    String label =
        group.conversation.title + "\n" + getString(R.string.groups_count, group.memberCount);
    if (group.myRole != null && !group.myRole.isEmpty())
      label += " • " + getString(R.string.groups_my_role, role(group.myRole));
    // Timestamp is optional. Render only the server-provided value in the user's locale.
    if (group.conversation.updatedAt != null) {
      try {
        java.util.Date date =
            java.util.Date.from(java.time.Instant.parse(group.conversation.updatedAt));
        label +=
            "\n"
                + getString(
                    R.string.groups_updated,
                    java.text.DateFormat.getDateTimeInstance(
                            java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                        .format(date));
      } catch (java.time.format.DateTimeParseException ignored) {
        // An absent or unusable timestamp does not change the group row.
      }
    }
    return label;
  }

  private String errorMessage() {
    switch (vm.error) {
      case "INVALID_NAME":
        return getString(R.string.groups_invalid);
      case "INVALID_INVITEES":
        return getString(R.string.groups_invalid_invitees);
      case "BATCH_LIMIT":
        return getString(R.string.groups_limit);
      case "CREATE_PENDING":
        return getString(R.string.groups_create_pending);
      case "NETWORK_ERROR":
        return getString(R.string.groups_network_error);
      case "REQUEST_TIMEOUT":
      case "HTTP_408":
        return getString(R.string.groups_timeout);
      case "HTTP_401":
        return getString(R.string.groups_auth_error);
      case "HTTP_403":
      case "HTTP_404":
        return getString(R.string.groups_access_error);
      case "HTTP_400":
      case "HTTP_422":
        return getString(R.string.groups_request_invalid);
      case "HTTP_409":
        return getString(R.string.groups_conflict);
      default:
        if (vm.error.equals("DIRECTORY_UNAVAILABLE")
            || (vm.error.equals("HTTP_503")
                && "create".equals(vm.screen())
                && !vm.hasPendingCreate())) return getString(R.string.groups_directory_missing);
        if (vm.error.startsWith("HTTP_5")) return getString(R.string.groups_server_error);
        return getString(R.string.groups_error, vm.error);
    }
  }

  private int invitationStatus(String status) {
    switch (status) {
      case "ACCEPTED":
        return R.string.groups_status_accepted;
      case "REJECTED":
        return R.string.groups_status_rejected;
      case "CANCELLED":
        return R.string.groups_status_cancelled;
      default:
        return R.string.groups_status_pending;
    }
  }

  private MaterialButton button(LinearLayout parent, int label, Runnable action) {
    MaterialButton b = new MaterialButton(this);
    b.setText(label);
    b.setAllCaps(false);
    b.setCornerRadius(dp(12));
    if (label != R.string.groups_create && label != R.string.groups_submit) {
      b.setBackgroundTintList(
          android.content.res.ColorStateList.valueOf(getColor(R.color.home_surface)));
      b.setTextColor(getColor(R.color.groups_primary));
      b.setStrokeColor(
          android.content.res.ColorStateList.valueOf(getColor(R.color.groups_secondary)));
      b.setStrokeWidth(dp(1));
    }
    b.setMinHeight((int) (48 * getResources().getDisplayMetrics().density));
    b.setEnabled(!vm.busy);
    b.setOnClickListener(v -> action.run());
    parent.addView(b);
    return b;
  }

  private TextInputEditText input(int hint, String value) {
    TextInputLayout field = new TextInputLayout(this);
    field.setHint(hint);
    field.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
    field.setBoxCornerRadii(dp(12), dp(12), dp(12), dp(12));
    TextInputEditText edit = new TextInputEditText(this);
    edit.setText(value);
    edit.setSingleLine(true);
    edit.setEnabled(!vm.busy);
    field.addView(edit, new LinearLayout.LayoutParams(-1, -2));
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
    params.bottomMargin = dp(8);
    controls.addView(field, params);
    return edit;
  }

  private void text(String value) {
    TextView t = new TextView(this);
    t.setText(value);
    t.setTextSize(20);
    t.setTextColor(getColor(R.color.groups_primary));
    t.setPadding(0, dp(12), 0, dp(12));
    controls.addView(t);
  }

  private int dp(int value) {
    return Math.round(value * getResources().getDisplayMetrics().density);
  }

  private void showDialog(MaterialAlertDialogBuilder builder) {
    if (!dependencies.scope.hasAccess()) return;
    dismissDialog();
    activeDialog = builder.show();
    activeDialog.setOnDismissListener(dialog -> {
      if (activeDialog == dialog) activeDialog = null;
    });
  }

  private void dismissDialog() {
    if (activeDialog != null) {
      activeDialog.dismiss();
      activeDialog = null;
    }
  }

  @Override
  protected void onRestart() {
    super.onRestart();
    if (vm != null) vm.resumeManagement();
  }

  @Override
  protected void onStart() {
    super.onStart();
    if (dependencies != null && !dependencies.scope.isCurrent()) {
      dependencies.scope.close();
      finish();
    } else if (dependencies != null) dependencies.scope.sessionChanged();
  }

  @Override
  protected void onDestroy() {
    dismissDialog();
    if (scopeClosure != null) scopeClosure.close();
    if (scopeAccess != null) scopeAccess.close();
    super.onDestroy();
  }
}
