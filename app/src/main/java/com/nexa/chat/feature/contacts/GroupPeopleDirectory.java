package com.nexa.chat.feature.contacts;

import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import com.nexa.chat.feature.groups.model.GroupModels.Page;
import com.nexa.chat.feature.groups.model.GroupModels.Person;
import com.nexa.chat.feature.groups.repository.GroupRepository.Result;
import com.nexa.chat.feature.groups.repository.PeopleDirectory;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import retrofit2.Retrofit;
import retrofit2.http.Body;
import retrofit2.http.GET;
import retrofit2.http.POST;
import retrofit2.http.Query;

/** TV1 adapter for server-filtered Groups picker results. Results confer no invitation authority. */
public final class GroupPeopleDirectory implements PeopleDirectory {
    private static final PhoneNumberUtil PHONES = PhoneNumberUtil.getInstance();
    private final GroupsAccountScope scope;
    private final Api api;
    private final Set<Call<PeoplePage>> pending = new HashSet<>();
    private boolean closed;

    public GroupPeopleDirectory(Retrofit scopedRetrofit, GroupsAccountScope scope) {
        this.scope = scope;
        this.api = scopedRetrofit.create(Api.class);
    }

    @Override public String currentUserId() { return scope.userId().toString(); }

    @Override public void friends(int page, Result<Page<Person>> result) {
        if (!validPage(page)) {
            deliver(result, callback -> callback.failure("HTTP_400"));
            return;
        }
        enqueue(api.friends(page), page, false, result);
    }

    @Override public void searchPhone(String phone, int page, Result<Page<Person>> result) {
        String e164 = normalize(phone);
        if (e164 == null || !validPage(page)) {
            deliver(result, callback -> callback.failure("HTTP_400"));
            return;
        }
        enqueue(api.search(page, new Search(e164)), page, true, result);
    }

    private void enqueue(Call<PeoplePage> call, int page, boolean search, Result<Page<Person>> result) {
        if (!scope.hasAccess()) return;
        synchronized (this) {
            if (closed) return;
            pending.add(call);
        }
        call.enqueue(new Callback<PeoplePage>() {
            @Override public void onResponse(Call<PeoplePage> request, Response<PeoplePage> response) {
                if (response.errorBody() != null) response.errorBody().close();
                if (!finish(request)) return;
                if (search && response.code() == 404) {
                    var empty = new Page<Person>();
                    empty.page = page;
                    deliver(result, callback -> callback.success(empty));
                } else if (!response.isSuccessful()) {
                    deliver(result, callback -> callback.failure("HTTP_" + response.code()));
                } else {
                    var mapped = project(response.body(), page);
                    deliver(result, callback -> {
                        if (mapped == null) callback.failure("NETWORK_ERROR");
                        else callback.success(mapped);
                    });
                }
            }

            @Override public void onFailure(Call<PeoplePage> request, Throwable failure) {
                if (finish(request)) deliver(result, callback -> callback.failure("NETWORK_ERROR"));
            }
        });
    }

    private synchronized boolean finish(Call<PeoplePage> call) {
        return pending.remove(call) && !closed;
    }

    private void deliver(Result<Page<Person>> result, Consumer<Result<Page<Person>>> action) {
        if (!scope.hasAccess()) return;
        scope.dispatch(() -> {
            synchronized (this) {
                if (closed) return;
            }
            if (scope.hasAccess()) action.accept(result);
        });
    }

    private Page<Person> project(PeoplePage response, int requestedPage) {
        if (response == null || response.items == null || response.hasNext == null
                || response.page == null || response.page != requestedPage) return null;
        var page = new Page<Person>();
        var people = new ArrayList<Person>();
        for (PersonRow row : response.items) {
            if (row == null || !Boolean.TRUE.equals(row.eligible) || row.displayName == null) continue;
            try {
                if (row.id == null) continue;
                UUID id = UUID.fromString(row.id);
                if (id.toString().equals(row.id) && !scope.userId().equals(id)) {
                    people.add(new Person(row.id, row.displayName, true));
                }
            } catch (IllegalArgumentException invalid) {
                // An invalid peer identifier is never offered as a selection.
            }
        }
        page.items = java.util.Collections.unmodifiableList(people);
        page.hasNext = response.hasNext;
        page.page = requestedPage;
        return page;
    }

    private static boolean validPage(int page) { return page >= 0 && page <= 100_000; }

    private static String normalize(String phone) {
        if (phone == null) return null;
        String input = phone.trim();
        if (!input.matches("[+][0-9 ().-]{1,32}")) return null;
        try {
            var parsed = PHONES.parse(input, null);
            if (!PHONES.isValidNumber(parsed)) return null;
            String normalized = PHONES.format(parsed, PhoneNumberUtil.PhoneNumberFormat.E164);
            return normalized.matches("[+][1-9][0-9]{1,14}") ? normalized : null;
        } catch (NumberParseException invalid) {
            return null;
        }
    }

    @Override public void close() {
        List<Call<PeoplePage>> retired;
        synchronized (this) {
            if (closed) return;
            closed = true;
            retired = new ArrayList<>(pending);
            pending.clear();
        }
        retired.forEach(Call::cancel);
    }

    interface Api {
        @GET("/api/v1/groups/people/friends") Call<PeoplePage> friends(@Query("page") int page);
        @POST("/api/v1/groups/people/search")
        Call<PeoplePage> search(@Query("page") int page, @Body Search search);
    }

    static final class Search {
        final String phoneE164;
        Search(String phoneE164) { this.phoneE164 = phoneE164; }
    }

    static final class PeoplePage {
        List<PersonRow> items;
        Boolean hasNext;
        Integer page;
    }

    static final class PersonRow {
        String id;
        String displayName;
        Boolean eligible;
    }
}
