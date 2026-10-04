package com.myapp.identityservice.unit;

import com.myapp.identityservice.domain.ContactAlias;
import com.myapp.identityservice.domain.User;
import com.myapp.identityservice.dto.request.SetContactAliasRequest;
import com.myapp.identityservice.dto.response.BatchResolveResponse;
import com.myapp.identityservice.dto.response.ContactAliasResponse;
import com.myapp.identityservice.exception.NotFoundException;
import com.myapp.identityservice.repository.ContactAliasRepository;
import com.myapp.identityservice.repository.UserRepository;
import com.myapp.identityservice.service.BatchResolveService;
import com.myapp.identityservice.service.ContactAliasService;
import com.myapp.identityservice.util.CuidGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ContactAliasAndBatchResolveServiceTest {

    @Mock
    private ContactAliasRepository aliasRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private CuidGenerator cuidGenerator;

    private ContactAliasService aliasService;

    @BeforeEach
    void setUp() {
        aliasService = new ContactAliasService(aliasRepository, userRepository, cuidGenerator);
    }

    private static ContactAlias alias(String id, String owner, String target, String name) {
        ContactAlias a = new ContactAlias();
        a.setId(id);
        a.setOwnerUserId(owner);
        a.setTargetUserId(target);
        a.setAliasName(name);
        return a;
    }

    private static User user(String id, String name, boolean verified) {
        User u = new User();
        u.setId(id);
        u.setName(name);
        u.setVerified(verified);
        return u;
    }

    @Nested
    @DisplayName("ContactAliasService")
    class AliasTests {

        @Test
        @DisplayName("setAlias rejects an unknown target user")
        void shouldRejectUnknownTarget() {
            SetContactAliasRequest r = new SetContactAliasRequest();
            r.setTargetUserId("ghost");
            r.setAliasName("Mom");
            when(userRepository.findById("ghost")).thenReturn(Optional.empty());

            NotFoundException ex = assertThrows(NotFoundException.class, () -> aliasService.setAlias("me", r));
            assertEquals("Target user not found: ghost", ex.getMessage());
            verifyNoInteractions(aliasRepository);
        }

        @Test
        @DisplayName("setAlias creates a new alias with a generated id")
        void shouldCreateAlias() {
            SetContactAliasRequest r = new SetContactAliasRequest();
            r.setTargetUserId("t");
            r.setAliasName("Mom");
            when(userRepository.findById("t")).thenReturn(Optional.of(user("t", "Jane", true)));
            when(aliasRepository.findByOwnerUserIdAndTargetUserId("me", "t")).thenReturn(Optional.empty());
            when(cuidGenerator.generate()).thenReturn("alias-id");
            when(aliasRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            ContactAliasResponse result = aliasService.setAlias("me", r);

            assertEquals("alias-id", result.getId());
            assertEquals("t", result.getTargetUserId());
            assertEquals("Mom", result.getAliasName());
        }

        @Test
        @DisplayName("setAliasInternal updates an existing alias in place (upsert, same id)")
        void shouldUpdateExistingAlias() {
            ContactAlias existing = alias("existing-id", "me", "t", "Old");
            when(aliasRepository.findByOwnerUserIdAndTargetUserId("me", "t")).thenReturn(Optional.of(existing));
            when(aliasRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            ContactAliasResponse result = aliasService.setAliasInternal("me", "t", "New");

            assertEquals("existing-id", result.getId());
            assertEquals("New", result.getAliasName());
            verifyNoInteractions(cuidGenerator);
        }

        @Test
        @DisplayName("getAliases maps every alias of the owner")
        void shouldListAliases() {
            when(aliasRepository.findByOwnerUserId("me"))
                    .thenReturn(List.of(alias("a1", "me", "t1", "One"), alias("a2", "me", "t2", "Two")));

            List<ContactAliasResponse> result = aliasService.getAliases("me");

            assertEquals(2, result.size());
            assertEquals("Two", result.get(1).getAliasName());
        }

        @Test
        @DisplayName("getAliases returns an empty list when the owner has none")
        void shouldReturnEmptyAliases() {
            when(aliasRepository.findByOwnerUserId("me")).thenReturn(List.of());

            assertTrue(aliasService.getAliases("me").isEmpty());
        }

        @Test
        @DisplayName("getAliasMap keys aliases by target user id")
        void shouldBuildAliasMap() {
            when(aliasRepository.findByOwnerUserIdAndTargetUserIdIn("me", List.of("t1", "t2")))
                    .thenReturn(List.of(alias("a1", "me", "t1", "One")));

            assertEquals(Map.of("t1", "One"), aliasService.getAliasMap("me", List.of("t1", "t2")));
        }
    }

    @Nested
    @DisplayName("BatchResolveService")
    class BatchResolveTests {

        private BatchResolveService batchService;

        @BeforeEach
        void setUp() {
            batchService = new BatchResolveService(userRepository, aliasService);
        }

        @Test
        @DisplayName("Returns canonical name, verification and the viewer's own alias; unknown ids are omitted")
        void shouldResolveWithViewerAliases() {
            List<String> ids = List.of("u1", "u2", "missing");
            when(userRepository.findByIdIn(ids)).thenReturn(List.of(user("u1", "Jane", true), user("u2", null, false)));
            when(aliasRepository.findByOwnerUserIdAndTargetUserIdIn("viewer", ids))
                    .thenReturn(List.of(alias("a", "viewer", "u2", "Plumber")));

            BatchResolveResponse result = batchService.batchResolve(ids, "viewer");

            assertEquals(2, result.getUsers().size());
            assertEquals("Jane", result.getUsers().get("u1").getCanonicalName());
            assertTrue(result.getUsers().get("u1").isVerified());
            assertNull(result.getUsers().get("u1").getViewerAlias());
            assertNull(result.getUsers().get("u2").getCanonicalName());
            assertFalse(result.getUsers().get("u2").isVerified());
            assertEquals("Plumber", result.getUsers().get("u2").getViewerAlias());
            assertFalse(result.getUsers().containsKey("missing"));
        }

        @Test
        @DisplayName("Aliases are looked up only for the requesting viewer")
        void shouldScopeAliasesToViewer() {
            List<String> ids = List.of("u1");
            when(userRepository.findByIdIn(ids)).thenReturn(List.of(user("u1", "Jane", true)));
            when(aliasRepository.findByOwnerUserIdAndTargetUserIdIn("viewer-b", ids)).thenReturn(List.of());

            BatchResolveResponse result = batchService.batchResolve(ids, "viewer-b");

            assertNull(result.getUsers().get("u1").getViewerAlias());
            verify(aliasRepository).findByOwnerUserIdAndTargetUserIdIn("viewer-b", ids);
        }

        @Test
        @DisplayName("Duplicate ids in the request resolve to a single entry")
        void shouldHandleDuplicateIds() {
            List<String> ids = List.of("u1", "u1");
            when(userRepository.findByIdIn(ids)).thenReturn(List.of(user("u1", "Jane", true)));
            when(aliasRepository.findByOwnerUserIdAndTargetUserIdIn("v", ids)).thenReturn(List.of());

            assertEquals(1, batchService.batchResolve(ids, "v").getUsers().size());
        }

        @Test
        @DisplayName("No matching users -> empty map")
        void shouldReturnEmptyMap() {
            when(userRepository.findByIdIn(List.of("x"))).thenReturn(List.of());
            when(aliasRepository.findByOwnerUserIdAndTargetUserIdIn("v", List.of("x"))).thenReturn(List.of());

            assertTrue(batchService.batchResolve(List.of("x"), "v").getUsers().isEmpty());
        }
    }
}
