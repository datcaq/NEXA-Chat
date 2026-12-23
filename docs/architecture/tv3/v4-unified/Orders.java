import java.nio.file.*;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

public class Orders {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }

    public static void main(String[] args) throws Exception {
        for (String db : args) {
            check(db.matches("order_[a-f0-9]{12}"));
            var ds = new DriverManagerDataSource("jdbc:postgresql://db:5432/" + db,
                    "nexa_staging", Files.readString(Path.of("/run/password")).trim());
            var sql = new JdbcTemplate(ds);
            var premium = Flyway.configure().dataSource(ds).table("premium_lab_history")
                    .locations("classpath:premium-lab", "classpath:premium-unified")
                    .baselineVersion("0").baselineOnMigrate(true).load();
            var v4 = Flyway.configure().dataSource(ds).table("v4_candidate_history")
                    .locations("classpath:v4-candidate").baselineVersion("0").baselineOnMigrate(true).load();
            boolean first = db.equals(args[0]);
            if (first) check(premium.migrate().migrationsExecuted == 10);
            sql.execute("create table v4_operation(marker int)");
            try {
                v4.migrate();
                throw new AssertionError("expected collision");
            } catch (org.flywaydb.core.api.FlywayException expected) {
                check(expected.getMessage().contains("v4_operation"));
                check(sql.queryForObject("select to_regclass('v4_revision') is null and to_regclass('v4_password_attempts') is null", Boolean.class));
            }
            sql.execute("alter table v4_operation rename to rehearsal_marker");
            var previous = Flyway.configure().dataSource(ds).table("v4_candidate_history")
                    .locations("classpath:v4-candidate").baselineVersion("0").baselineOnMigrate(true)
                    .target("20261219.401").load();
            check(previous.migrate().migrationsExecuted == 1);
            int actors = sql.update("insert into v4_revision(actor,kind,revision) select user_id,'archived',7 from nexa_auth_candidate.accounts");
            check(actors > 0);
            check(v4.migrate().migrationsExecuted == 1);
            check(sql.queryForObject("select count(*) from v4_revision where revision=7",Integer.class) == actors);
            check(sql.queryForObject("select count(*) from v4_reauth",Integer.class) == 0);
            System.out.println("PASS populated V401 to V402 preserved revisions");
            if (!first) check(premium.migrate().migrationsExecuted == 10);
            for (var f : new Flyway[]{premium, v4}) {
                f.validate();
                check(f.migrate().migrationsExecuted == 0);
            }
            System.out.println("PASS rollback, recovery, repeat validation premiumFirst=" + first);
        }
    }
}
