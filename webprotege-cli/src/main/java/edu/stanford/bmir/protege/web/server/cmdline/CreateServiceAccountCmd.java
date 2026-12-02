package edu.stanford.bmir.protege.web.server.cmdline;

import com.mongodb.MongoClient;
import edu.stanford.bmir.protege.web.server.access.AccessManagerImpl;
import edu.stanford.bmir.protege.web.server.access.ApplicationResource;
import edu.stanford.bmir.protege.web.server.access.RoleOracleImpl;
import edu.stanford.bmir.protege.web.server.access.Subject;
import edu.stanford.bmir.protege.web.server.user.UserRecordConverter;
import edu.stanford.bmir.protege.web.server.user.UserRecordRepository;
import edu.stanford.bmir.protege.web.shared.access.BuiltInRole;
import edu.stanford.bmir.protege.web.shared.access.RoleId;
import edu.stanford.bmir.protege.web.shared.user.UserId;
import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.DefaultParser;
import org.apache.commons.cli.HelpFormatter;
import org.apache.commons.cli.Option;
import org.apache.commons.cli.Options;
import org.apache.commons.cli.ParseException;
import org.mongodb.morphia.Datastore;

import javax.annotation.Nonnull;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Creates or updates an account that another service (e.g. the SCS Manager)
 * uses through API keys. Runs without a terminal, so setup scripts can call it.
 * The login password is random and never shown: access goes through
 * {@code generate-api-key}. Running it again only adds missing roles.
 */
public class CreateServiceAccountCmd extends Cmd {

    private static final String NAME = "create-service-account";

    private static final RoleId DEFAULT_ROLE = BuiltInRole.PROJECT_CREATOR.getRoleId();

    private static final int PASSWORD_BYTES = 32;

    private static final int EXIT_USAGE = 2;

    public CreateServiceAccountCmd() {
        super(NAME, "Creates or updates a service account with application roles (no terminal needed). "
                + "--user <name> [--email <address>] [--role <role>]... (default role: ProjectCreator)");
    }

    @Override
    public void run(@Nonnull List<String> args) {
        Options options = new Options();
        options.addOption(Option.builder().longOpt("user").hasArg().required().desc("User name of the account").build());
        options.addOption(Option.builder().longOpt("email").hasArg().desc("E-mail address (default: empty)").build());
        options.addOption(Option.builder().longOpt("role").hasArg().desc("Application role, repeatable (default: ProjectCreator)").build());
        CommandLine cmdLine;
        try {
            cmdLine = new DefaultParser().parse(options, args.toArray(new String[0]));
        } catch (ParseException e) {
            System.out.printf("%s\n", e.getMessage());
            new HelpFormatter().printHelp(NAME, options);
            System.exit(EXIT_USAGE);
            return;
        }
        String userName = cmdLine.getOptionValue("user").trim();
        String emailAddress = cmdLine.getOptionValue("email", "").trim();
        Set<RoleId> requestedRoles = new LinkedHashSet<>();
        String[] roleNames = cmdLine.getOptionValues("role");
        if (roleNames == null) {
            requestedRoles.add(DEFAULT_ROLE);
        }
        else {
            for (String roleName : roleNames) {
                Optional<RoleId> role = findBuiltInRole(roleName.trim());
                if (role.isEmpty()) {
                    System.out.printf("Unknown role '%s'. Known roles: %s\n", roleName, knownRoleNames());
                    System.exit(EXIT_USAGE);
                    return;
                }
                requestedRoles.add(role.get());
            }
        }

        MongoClient mongoClient = WebProtegeCli.getMongoClient();
        try {
            Datastore datastore = SetupTools.getMorphia().createDatastore(mongoClient, SetupTools.DB_NAME);
            UserRecordRepository userRecordRepository = new UserRecordRepository(
                    mongoClient.getDatabase(SetupTools.DB_NAME), new UserRecordConverter());
            if (userRecordRepository.findOne(UserId.getUserId(userName)).isPresent()) {
                System.out.printf("Account %s exists; keeping its password.\n", userName);
            }
            else {
                userRecordRepository.save(SetupTools.newUserRecord(userName, emailAddress, randomPassword()));
                System.out.printf("Account %s created.\n", userName);
            }
            // Keep roles assigned earlier (e.g. SystemAdmin) and add the requested ones.
            // setAssignedRoles stores the action closure, so no rebuild-permissions is needed.
            AccessManagerImpl accessManager = new AccessManagerImpl(RoleOracleImpl.get(), datastore);
            Subject subject = Subject.forUser(userName);
            Set<RoleId> roles = new LinkedHashSet<>(accessManager.getAssignedRoles(subject, ApplicationResource.get()));
            roles.addAll(requestedRoles);
            accessManager.setAssignedRoles(subject, ApplicationResource.get(), roles);
            System.out.printf("Application roles of %s: %s\n", userName, roleIds(roles));
        } finally {
            mongoClient.close();
        }
    }

    private static Optional<RoleId> findBuiltInRole(@Nonnull String roleName) {
        return Arrays.stream(BuiltInRole.values())
                     .map(BuiltInRole::getRoleId)
                     .filter(roleId -> roleId.getId().equals(roleName))
                     .findFirst();
    }

    private static String knownRoleNames() {
        return String.join(", ", Arrays.stream(BuiltInRole.values()).map(role -> role.getRoleId().getId()).toArray(String[]::new));
    }

    private static String roleIds(@Nonnull Set<RoleId> roles) {
        return String.join(", ", roles.stream().map(RoleId::getId).toArray(String[]::new));
    }

    private static String randomPassword() {
        byte[] bytes = new byte[PASSWORD_BYTES];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
