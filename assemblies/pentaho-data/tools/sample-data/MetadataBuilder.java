/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.pentaho.di.core.KettleClientEnvironment;
import org.pentaho.di.core.database.DatabaseMeta;
import org.pentaho.metadata.model.Category;
import org.pentaho.metadata.model.Domain;
import org.pentaho.metadata.model.LogicalColumn;
import org.pentaho.metadata.model.LogicalModel;
import org.pentaho.metadata.model.LogicalRelationship;
import org.pentaho.metadata.model.LogicalTable;
import org.pentaho.metadata.model.SqlDataSource;
import org.pentaho.metadata.model.SqlPhysicalColumn;
import org.pentaho.metadata.model.SqlPhysicalModel;
import org.pentaho.metadata.model.SqlPhysicalTable;
import org.pentaho.metadata.model.concept.Concept;
import org.pentaho.metadata.model.concept.security.Security;
import org.pentaho.metadata.model.concept.security.SecurityOwner;
import org.pentaho.metadata.model.concept.types.AggregationType;
import org.pentaho.metadata.model.concept.types.DataType;
import org.pentaho.metadata.model.concept.types.FieldType;
import org.pentaho.metadata.model.concept.types.LocaleType;
import org.pentaho.metadata.model.concept.types.LocalizedString;
import org.pentaho.metadata.model.concept.types.RelationshipType;
import org.pentaho.metadata.model.concept.types.TargetColumnType;
import org.pentaho.metadata.model.concept.types.TargetTableType;
import org.pentaho.metadata.query.impl.sql.MappedQuery;
import org.pentaho.metadata.query.impl.sql.SqlGenerator;
import org.pentaho.metadata.query.model.Query;
import org.pentaho.metadata.query.model.Selection;
import org.pentaho.metadata.util.XmiParser;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds a Pentaho Metadata domain (.xmi) from a metadata_spec.py JSON spec.
 *
 * <pre>
 *   java -cp "pentaho/WEB-INF/lib/*:." MetadataBuilder spec.json out.xmi
 *   java -cp "pentaho/WEB-INF/lib/*:hsqldb.jar:." MetadataBuilder --verify out.xmi jdbc:hsqldb:file:/path/db
 * </pre>
 *
 * --verify re-parses the .xmi and, for every model, generates SQL with SqlGenerator for one query per category
 * (that category's columns plus the model's first measure) and runs it, so broken joins or columns fail here. For
 * every outer join it also checks that a query of the first table's columns returns every row of that table.
 */
public class MetadataBuilder {

  private static final String LOCALE = "en_US";

  public static void main( String[] args ) throws Exception {
    if ( args.length == 3 && "--verify".equals( args[ 0 ] ) ) {
      verify( new File( args[ 1 ] ), args[ 2 ] );
      return;
    }
    JsonNode spec = new ObjectMapper().readTree( new File( args[ 0 ] ) );
    Domain domain = build( spec );
    String xmi = new XmiParser().generateXmi( domain );
    Files.write( new File( args[ 1 ] ).toPath(), xmi.getBytes( StandardCharsets.UTF_8 ) );
    System.out.println( "wrote " + args[ 1 ] + " (" + domain.getLogicalModels().size() + " models)" );
  }

  private static LocalizedString str( String s ) {
    return new LocalizedString( LOCALE, s );
  }

  static Domain build( JsonNode spec ) {
    Domain domain = new Domain();
    String domainId = spec.get( "domainId" ).asText();
    domain.setId( domainId );
    domain.setName( str( spec.get( "name" ).asText() ) );
    domain.setDescription( str( spec.get( "description" ).asText() ) );
    domain.setLocales( Collections.singletonList( new LocaleType( LOCALE, "English (US)" ) ) );

    SqlDataSource ds = new SqlDataSource();
    ds.setType( SqlDataSource.DataSourceType.JNDI );
    ds.setDatabaseName( spec.get( "connection" ).asText() );   // resolved by name to the Pentaho connection
    ds.setDialectType( "HYPERSONIC" );

    SqlPhysicalModel physical = new SqlPhysicalModel();
    physical.setId( spec.get( "connection" ).asText() );
    physical.setName( str( spec.get( "connection" ).asText() ) );
    physical.setDatasource( ds );
    physical.setDomain( domain );
    domain.addPhysicalModel( physical );

    Map<String, SqlPhysicalTable> tables = new HashMap<>();
    Map<String, SqlPhysicalColumn> columns = new HashMap<>();
    spec.get( "tables" ).fields().forEachRemaining( e -> {
      SqlPhysicalTable t = new SqlPhysicalTable( physical );
      t.setId( "PT_" + e.getKey() );
      t.setName( str( e.getKey() ) );
      t.setTargetTable( e.getKey() );
      t.setTargetSchema( "PUBLIC" );
      t.setTargetTableType( TargetTableType.TABLE );
      for ( JsonNode c : e.getValue() ) {
        SqlPhysicalColumn col = new SqlPhysicalColumn( t );
        String name = c.get( 0 ).asText();
        col.setId( "PC_" + e.getKey() + "_" + name );
        col.setName( str( name ) );
        col.setTargetColumn( name );
        col.setTargetColumnType( TargetColumnType.COLUMN_NAME );
        col.setDataType( DataType.valueOf( c.get( 1 ).asText() ) );
        col.setAggregationType( AggregationType.NONE );
        t.addPhysicalColumn( col );
        columns.put( e.getKey() + "." + name, col );
      }
      physical.addPhysicalTable( t );
      tables.put( e.getKey(), t );
    } );

    for ( JsonNode m : spec.get( "models" ) ) {
      LogicalModel model = new LogicalModel();
      String modelId = "BV_" + m.get( "id" ).asText();
      model.setId( modelId );
      model.setName( str( m.get( "name" ).asText() ) );
      model.setDescription( str( m.get( "description" ).asText() ) );
      model.setPhysicalModel( physical );
      model.setDomain( domain );
      // CWBA-445: without this only administrators can read the model, and the samples in /public fail for everyone else.
      // Everyone signed in may read it (the data is synthetic); changing it is for administrators.
      Security security = new Security();
      security.putOwnerRights( new SecurityOwner( SecurityOwner.OwnerType.ROLE, "Administrator" ), 31 );
      security.putOwnerRights( new SecurityOwner( SecurityOwner.OwnerType.ROLE, "Authenticated" ), 1 );
      model.setProperty( Concept.SECURITY_PROPERTY, security );

      Map<String, LogicalTable> lts = new HashMap<>();
      String fact = m.get( "tables" ).get( 0 ).asText();
      for ( JsonNode tn : m.get( "tables" ) ) {
        String tname = tn.asText();
        LogicalTable lt = new LogicalTable();
        // CWBA-525: SqlGenerator lists a query's tables in the order of these ids (a TreeSet), and HSQLDB joins them in
        // that order. The model's first table, its fact table, gets "0_" so it comes first and every other table joins to
        // it; otherwise two dimensions with nothing between them (CUSTOMER, DIM_DATE) made a cross product of seconds.
        // Reports and queries name models, categories and columns, never these ids.
        lt.setId( "BT_" + m.get( "id" ).asText() + "_" + ( tname.equals( fact ) ? "0_" : "" ) + tname );
        lt.setName( str( tname ) );
        lt.setPhysicalTable( tables.get( tname ) );
        lt.setLogicalModel( model );
        model.addLogicalTable( lt );
        lts.put( tname, lt );
      }

      // one logical column per (table, column, aggregation): a column can appear as an attribute and as a measure
      Map<String, LogicalColumn> lcs = new HashMap<>();
      for ( JsonNode catNode : m.get( "categories" ) ) {
        Category cat = new Category();
        String catName = catNode.get( "name" ).asText();
        cat.setId( "BC_" + m.get( "id" ).asText() + "_" + catName.toUpperCase().replaceAll( "[^A-Z0-9]+", "_" ) );
        cat.setName( str( catName ) );
        for ( JsonNode c : catNode.get( "columns" ) ) {
          String tname = c.get( 0 ).asText();
          String cname = c.get( 1 ).asText();
          String label = c.get( 2 ).asText();
          AggregationType agg = AggregationType.valueOf( c.get( 3 ).asText() );
          SqlPhysicalColumn pc = columns.get( tname + "." + cname );
          if ( pc == null ) {
            throw new IllegalArgumentException( "no column " + tname + "." + cname );
          }
          String key = tname + "." + cname + "." + agg;
          LogicalColumn lc = lcs.get( key );
          if ( lc == null ) {
            lc = new LogicalColumn();
            lc.setId( "LC_" + m.get( "id" ).asText() + "_" + tname + "_" + cname
              + ( agg == AggregationType.NONE ? "" : "_" + agg ) );
            lc.setName( str( label ) );
            lc.setPhysicalColumn( pc );
            lc.setLogicalTable( lts.get( tname ) );
            lc.setDataType( pc.getDataType() );
            lc.setAggregationType( agg );
            if ( agg != AggregationType.NONE ) {
              List<AggregationType> aggs = new ArrayList<>();
              aggs.add( agg );
              for ( AggregationType a : new AggregationType[] { AggregationType.SUM, AggregationType.AVERAGE,
                AggregationType.MINIMUM, AggregationType.MAXIMUM, AggregationType.COUNT } ) {
                if ( !aggs.contains( a ) && agg != AggregationType.COUNT_DISTINCT && agg != AggregationType.COUNT ) {
                  aggs.add( a );
                }
              }
              lc.setAggregationList( aggs );
              lc.setFieldType( FieldType.FACT );
            } else {
              lc.setFieldType( FieldType.DIMENSION );
            }
            if ( c.size() > 4 && !c.get( 4 ).isNull() ) {
              lc.setProperty( "mask", c.get( 4 ).asText() );
            }
            lts.get( tname ).addLogicalColumn( lc );
            lcs.put( key, lc );
          }
          cat.addLogicalColumn( lc );
        }
        model.addCategory( cat );
      }

      // joins need a key column on each side; add hidden key columns where the model doesn't expose them
      for ( JsonNode j : m.get( "joins" ) ) {
        LogicalRelationship r = new LogicalRelationship();
        r.setLogicalModel( model );
        r.setFromTable( lts.get( j.get( 0 ).asText() ) );
        r.setFromColumn( keyColumn( lts, lcs, columns, m, j.get( 0 ).asText(), j.get( 1 ).asText() ) );
        r.setToTable( lts.get( j.get( 2 ).asText() ) );
        r.setToColumn( keyColumn( lts, lcs, columns, m, j.get( 2 ).asText(), j.get( 3 ).asText() ) );
        r.setRelationshipType( joinType( j.get( 4 ).asText() ) );
        model.addLogicalRelationship( r );
      }
      domain.addLogicalModel( model );
    }
    return domain;
  }

  private static LogicalColumn keyColumn( Map<String, LogicalTable> lts, Map<String, LogicalColumn> lcs,
                                          Map<String, SqlPhysicalColumn> columns, JsonNode m, String table,
                                          String column ) {
    String key = table + "." + column + "." + AggregationType.NONE;
    LogicalColumn lc = lcs.get( key );
    if ( lc == null ) {
      SqlPhysicalColumn pc = columns.get( table + "." + column );
      lc = new LogicalColumn();
      lc.setId( "LC_" + m.get( "id" ).asText() + "_" + table + "_" + column );
      lc.setName( str( column ) );
      lc.setPhysicalColumn( pc );
      lc.setLogicalTable( lts.get( table ) );
      lc.setDataType( pc.getDataType() );
      lc.setAggregationType( AggregationType.NONE );
      lc.setProperty( "hidden", Boolean.TRUE );
      lts.get( table ).addLogicalColumn( lc );
      lcs.put( key, lc );
    }
    return lc;
  }

  /**
   * The spec's join type (CWBA-510). In Pentaho Metadata's SqlGenerator, _0_N is a LEFT OUTER join (every row of the
   * relationship's from table), _N_0 a RIGHT OUTER one (every row of the to table), _N_1 an inner one.
   */
  static RelationshipType joinType( String spec ) {
    switch ( spec ) {
      case "N:1":
        return RelationshipType._N_1;
      case "0:N":
        return RelationshipType._0_N;
      default:
        throw new IllegalArgumentException( "Unknown join type \"" + spec + "\": use N:1 (inner) or 0:N (every row of the"
          + " first table)" );
    }
  }

  static void verify( File xmi, String jdbcUrl ) throws Exception {
    KettleClientEnvironment.init();
    Domain domain;
    try ( FileInputStream in = new FileInputStream( xmi ) ) {
      domain = new XmiParser().parseXmi( in );
    }
    DatabaseMeta dbMeta = new DatabaseMeta( "verify", "HYPERSONIC", "Native", "localhost", "verify", "", "sa", "" );
    int queries = 0;
    int failures = 0;
    try ( Connection conn = DriverManager.getConnection( jdbcUrl, "sa", "" ); Statement st = conn.createStatement() ) {
      for ( LogicalModel model : domain.getLogicalModels() ) {
        LogicalColumn firstMeasure = null;
        for ( Category c : model.getCategories() ) {
          for ( LogicalColumn lc : c.getLogicalColumns() ) {
            if ( firstMeasure == null && lc.getAggregationType() != AggregationType.NONE ) {
              firstMeasure = lc;
            }
          }
        }
        int cols = 0;
        for ( Category c : model.getCategories() ) {
          Query q = new Query( domain, model );
          for ( LogicalColumn lc : c.getLogicalColumns() ) {
            q.getSelections().add( new Selection( c, lc, lc.getAggregationType() ) );
            cols++;
          }
          if ( firstMeasure != null && !c.getLogicalColumns().contains( firstMeasure ) ) {
            q.getSelections().add( new Selection( null, firstMeasure, firstMeasure.getAggregationType() ) );
          }
          queries++;
          String sql = null;
          try {
            MappedQuery mq = new SqlGenerator().generateSql( q, LOCALE, null, dbMeta );
            sql = mq.getQuery();
            int rows = 0;
            try ( ResultSet rs = st.executeQuery( sql ) ) {
              while ( rs.next() ) {
                rows++;
              }
            }
            if ( rows == 0 ) {
              failures++;
              System.out.println( "  !! no rows: " + model.getName( LOCALE ) + " / " + c.getName( LOCALE ) );
            }
          } catch ( Exception e ) {
            failures++;
            System.out.println( "  FAIL " + model.getName( LOCALE ) + " / " + c.getName( LOCALE ) + ": " + e
              + ( sql != null ? "\n    " + sql.replace( '\n', ' ' ) : "" ) );
          }
        }
        System.out.printf( "  %-24s %2d categories, %3d columns%n", model.getName( LOCALE ),
          model.getCategories().size(), cols );
        // CWBA-510: an outer join keeps every row of its first table. One row per first-table row (its columns,
        // the key included, and one column of the other table) must come back as many rows as the table has.
        for ( LogicalRelationship r : model.getLogicalRelationships() ) {
          if ( r.getRelationshipType() == RelationshipType._N_1 ) {
            continue;
          }
          queries++;
          Query q = new Query( domain, model );
          LogicalColumn other = null;
          Category otherCategory = null;
          for ( Category c : model.getCategories() ) {
            for ( LogicalColumn lc : c.getLogicalColumns() ) {
              if ( lc.getAggregationType() != AggregationType.NONE ) {
                continue;
              }
              if ( lc.getLogicalTable() == r.getFromTable() ) {
                q.getSelections().add( new Selection( c, lc, AggregationType.NONE ) );
              } else if ( other == null && lc.getLogicalTable() == r.getToTable() ) {
                other = lc;
                otherCategory = c;
              }
            }
          }
          String join = model.getName( LOCALE ) + ": " + r.getFromTable().getId() + " to " + r.getToTable().getId() + " ("
            + r.getRelationshipType() + ")";
          if ( other == null || q.getSelections().isEmpty() ) {
            failures++;
            System.out.println( "  FAIL " + join + ": the model shows no column of one of its tables" );
            continue;
          }
          q.getSelections().add( new Selection( otherCategory, other, AggregationType.NONE ) );
          String table = String.valueOf( r.getFromTable().getPhysicalTable().getProperty( "target_table" ) );
          long expected;
          long got = 0;
          try ( ResultSet rs = st.executeQuery( "SELECT COUNT(*) FROM \"" + table + "\"" ) ) {
            rs.next();
            expected = rs.getLong( 1 );
          }
          try ( ResultSet rs = st.executeQuery( new SqlGenerator().generateSql( q, LOCALE, null, dbMeta ).getQuery() ) ) {
            while ( rs.next() ) {
              got++;
            }
          }
          boolean ok = got == expected;
          failures += ok ? 0 : 1;
          System.out.printf( "  %s %s: %,d rows, %s has %,d%n", ok ? "join" : "FAIL", join, got, table, expected );
        }
      }
    }
    System.out.println( queries + " queries, " + failures + " failures" );
    if ( failures > 0 ) {
      System.exit( 1 );
    }
  }
}
