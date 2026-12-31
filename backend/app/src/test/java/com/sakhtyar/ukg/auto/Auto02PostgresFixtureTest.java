package com.sakhtyar.ukg.auto;

import java.sql.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit disposable, empty loopback fixture only. Never the application's DataSource. */
@EnabledIfEnvironmentVariable(named="UKG_AUTO02_ISOLATED_PG",matches="true")
class Auto02PostgresFixtureTest {
    @Test void catalogChangeAndReadOnlyRejection() throws Exception {
        String url=System.getenv("UKG_AUTO02_FIXTURE_URL");
        assertNotNull(url);
        var match=java.util.regex.Pattern.compile("jdbc:postgresql://127\\.0\\.0\\.1:([0-9]{4,5})/(ukg_auto02_fixture_[a-z0-9_]{8,40})").matcher(url);
        assertTrue(match.matches(),"isolated fixture URL required");
        int port=Integer.parseInt(match.group(1));assertTrue(port>1024&&port<=65535&&port!=5432);
        var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(System.getenv("UKG_AUTO02_FIXTURE_USER"));ds.setPassword(System.getenv("UKG_AUTO02_FIXTURE_PASSWORD"));
        try(Connection c=ds.getConnection();Statement st=c.createStatement()){
            try(ResultSet rs=st.executeQuery("SELECT current_database()")){assertTrue(rs.next());assertEquals(match.group(2),rs.getString(1));}
            try(ResultSet rs=st.executeQuery("SELECT count(*) FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public'")){assertTrue(rs.next());assertEquals(0,rs.getInt(1),"fixture must be empty");}
            // Own objects in a confirmed disposable database only.
            st.execute("CREATE TABLE public.flyway_schema_history(version text, checksum integer, success boolean)");
            st.execute("INSERT INTO public.flyway_schema_history VALUES ('1',123,true)");
            st.execute("CREATE TABLE public.auto02_fixture_table(id integer PRIMARY KEY)");
            try {
                var collector=new PostgresCatalog(ds,"public",5,10000);
                var a=collector.collect();
                st.execute("ALTER TABLE public.auto02_fixture_table ADD COLUMN observed text");
                var b=collector.collect();
                assertEquals(a.facts().size()+1,b.facts().size());
                try(Connection readonly=ds.getConnection()){
                    readonly.setReadOnly(true);readonly.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);readonly.setAutoCommit(false);
                    try(Statement read=readonly.createStatement()){
                        read.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY");
                        try(ResultSet rs=read.executeQuery("SHOW transaction_read_only")){assertTrue(rs.next());assertEquals("on",rs.getString(1));}
                        assertEquals("25006",assertThrows(SQLException.class,()->read.execute("INSERT INTO public.auto02_fixture_table(id) VALUES (9)")).getSQLState());
                        readonly.rollback();
                        read.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY");
                        assertEquals("25006",assertThrows(SQLException.class,()->read.execute("CREATE TABLE public.auto02_forbidden(id integer)")).getSQLState());
                        readonly.rollback();
                    }
                }
            }finally{
                st.execute("DROP TABLE public.auto02_fixture_table");
                st.execute("DROP TABLE public.flyway_schema_history");
            }
        }
    }
}
