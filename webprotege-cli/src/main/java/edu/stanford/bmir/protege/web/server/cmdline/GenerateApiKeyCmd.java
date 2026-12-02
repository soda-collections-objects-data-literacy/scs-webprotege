package edu.stanford.bmir.protege.web.server.cmdline;

import com.mongodb.MongoClient;
import edu.stanford.bmir.protege.web.server.api.ApiKeyHasher;
import edu.stanford.bmir.protege.web.server.api.ApiKeyManager;
import edu.stanford.bmir.protege.web.server.api.UserApiKeyStoreImpl;
import edu.stanford.bmir.protege.web.server.user.UserRecordConverter;
import edu.stanford.bmir.protege.web.server.user.UserRecordRepository;
import edu.stanford.bmir.protege.web.shared.api.ApiKey;
import edu.stanford.bmir.protege.web.shared.user.UserId;
import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.DefaultParser;
import org.apache.commons.cli.HelpFormatter;
import org.apache.commons.cli.Option;
import org.apache.commons.cli.Options;
import org.apache.commons.cli.ParseException;
import org.mongodb.morphia.Datastore;

import javax.annotation.Nonnull;
import java.io.Console;
import java.util.List;

/**
 * Matthew Horridge
 * Stanford Center for Biomedical Informatics Research
 * 18 Apr 2018
 *
 * Without arguments it asks for user and purpose on the terminal. With
 * {@code --user} and {@code --purpose} it runs without a terminal, so setup
 * scripts can call it; {@code --quiet} prints only the key.
 */
public class GenerateApiKeyCmd extends Cmd {

    private static final String NAME = "generate-api-key";

    private static final int EXIT_USAGE = 2;

    private static final int EXIT_UNKNOWN_USER = 3;

    public GenerateApiKeyCmd() {
        super(NAME, "Generates an API key for a user. Interactive without arguments, or "
                + "--user <name> --purpose <text> [--quiet]");
    }

    @Override
    public void run(@Nonnull List<String> args) {
        if (args.isEmpty()) {
            runInteractive();
            return;
        }
        Options options = new Options();
        options.addOption(Option.builder().longOpt("user").hasArg().required().desc("Existing user name").build());
        options.addOption(Option.builder().longOpt("purpose").hasArg().required().desc("What the key is for").build());
        options.addOption(Option.builder().longOpt("quiet").desc("Print only the key").build());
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
        String purpose = cmdLine.getOptionValue("purpose").trim();
        MongoClient mongoClient = WebProtegeCli.getMongoClient();
        try {
            UserRecordRepository userRecordRepository = new UserRecordRepository(
                    mongoClient.getDatabase(SetupTools.DB_NAME), new UserRecordConverter());
            if (userRecordRepository.findOne(UserId.getUserId(userName)).isEmpty()) {
                System.out.printf("User %s does not exist; create it first (e.g. create-service-account).\n", userName);
                System.exit(EXIT_UNKNOWN_USER);
                return;
            }
            ApiKey key = createKeyManager(mongoClient).generateApiKeyForUser(UserId.getUserId(userName), purpose);
            if (cmdLine.hasOption("quiet")) {
                System.out.println(key.getKey());
            }
            else {
                System.out.printf("Generated API key for %s:\n\n    %s\n\n", userName, key.getKey());
                System.out.printf("Treat it as a password. It cannot be recovered; generate a new one if it is lost.\n");
            }
        } finally {
            mongoClient.close();
        }
    }

    private void runInteractive() {
        Console console = System.console();
        if (console == null) {
            System.out.printf("No terminal. Use: %s --user <name> --purpose <text> [--quiet]\n", NAME);
            System.exit(EXIT_USAGE);
            return;
        }
        MongoClient mongoClient = WebProtegeCli.getMongoClient();
        ApiKeyManager keyManager = createKeyManager(mongoClient);
        console.printf("Please enter the user name that they key will be generated from\n");
        String userName = console.readLine();
        console.printf("Please enter a purpose for the API key\n");
        String purpose = console.readLine();
        console.printf("Generating api key...");
        ApiKey key = keyManager.generateApiKeyForUser(UserId.getUserId(userName.trim()), purpose.trim());
        mongoClient.close();
        console.printf("\n");
        console.printf("Generated API key:\n\n");
        console.printf("    %s\n\n", key.getKey());
        console.printf("Please keep this API key safe.  Treat it as a password.\n");
        console.printf("You should NOT distribute it or store it in version control repositories.\n");
        console.printf("This API key cannot be recovered.  You will need to generate a new key if you lose this one.\n");
    }

    private static ApiKeyManager createKeyManager(@Nonnull MongoClient mongoClient) {
        Datastore datastore = SetupTools.getMorphia().createDatastore(mongoClient, SetupTools.DB_NAME);
        return new ApiKeyManager(new ApiKeyHasher(), new UserApiKeyStoreImpl(datastore));
    }
}
