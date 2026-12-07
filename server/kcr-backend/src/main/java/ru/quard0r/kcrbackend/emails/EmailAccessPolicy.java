package ru.quard0r.kcrbackend.emails;

import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.users.model.Role;
import ru.quard0r.kcrbackend.users.model.User;

public final class EmailAccessPolicy {

    private EmailAccessPolicy() {
    }

    public static void assertAccessAllowed(User actor, Client client)
    {
        if (actor.getRole() == Role.ADMIN)
        {
            return;
        }
        boolean ownClient = client.getAssignee() != null
                && actor.getId() == client.getAssignee().getId();
        if (!ownClient)
        {
            throw new DomainException(ErrorCode.EMAIL_ACCESS_FORBIDDEN);
        }
    }
}
