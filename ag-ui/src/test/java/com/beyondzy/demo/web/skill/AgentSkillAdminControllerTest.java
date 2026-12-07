package com.beyondzy.demo.web.skill;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.contract.AuthPrincipal;
import com.beyondzy.demo.domain.user.UserBean;
import com.beyondzy.demo.exception.skill.SkillException;
import com.beyondzy.demo.service.skill.SkillAdminService;
import com.beyondzy.demo.service.user.UserService;
import com.beyondzy.demo.web.skill.req.SaveAgentSkillsRequest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import reactor.core.publisher.Mono;

class AgentSkillAdminControllerTest {
    @Test
    void savesRequireRevisionAndUseAuthenticatedAdministrator() {
        var service=mock(SkillAdminService.class);var users=mock(UserService.class);
        var controller=new AgentSkillAdminController(service,users);
        var user=new UserBean();user.setId(1L);user.setIsAdmin(1);when(users.findById(1)).thenReturn(user);
        for (String value:new String[]{null,"","-1","1.5","9223372036854775808"}) {
            var request=new SaveAgentSkillsRequest(null,List.of(),value);
            assertEquals(400,assertThrows(SkillException.class,()->login(controller.replace("session-chat",request)).block()).status());
        }
        verifyNoInteractions(service);
        login(controller.replace("session-chat",new SaveAgentSkillsRequest(null,List.of(),"7"))).block();
        verify(service).replaceVersionBindings(1,"session-chat",List.of(),7);
        login(controller.replace("session-chat",new SaveAgentSkillsRequest(List.of("legacy"),null,"8"))).block();
        verify(service).replaceBindings(1,"session-chat",List.of("legacy"),8);
    }
    private static <T> Mono<T> login(Mono<T> work) {
        var auth=new UsernamePasswordAuthenticationToken(new AuthPrincipal(1,1,"test","test"),null,List.of());
        return work.contextWrite(ReactiveSecurityContextHolder.withAuthentication(auth));
    }
}
