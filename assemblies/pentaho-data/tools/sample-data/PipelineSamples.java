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

/*
 * The sample pipelines (CWBA-525): one transformation per sample subject, made with the Kettle API so the files are what
 * the engine itself writes. Every step is one the server runs for anyone (studio-pipelines Policy.EMBEDDED): Table input
 * on the subject's connection, Group by, Calculator, Sort rows and Dummy. A connection is named, never defined (the
 * samples' connections are defined once, in exportManifest.xml; .github/check-samples.py checks it).
 *
 *   W=<pentaho-server>/tomcat/webapps/pentaho/WEB-INF
 *   javac -proc:none -d /tmp/ps -cp "$W/lib/*" PipelineSamples.java
 *   java -cp "$W/classes:$W/lib/*:/tmp/ps" PipelineSamples ../../../pentaho-samples/src/main/resources/samples
 *   # run them against loaded copies of the databases (hsqldb jar on the class path), printing the first rows:
 *   java -cp "$W/classes:$W/lib/*:<hsqldb.jar>:/tmp/ps" PipelineSamples --run healthcare=jdbc:hsqldb:file:/path/healthcare ...
 */

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.pentaho.di.core.KettleEnvironment;
import org.pentaho.di.core.database.DatabaseMeta;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.core.row.ValueMetaInterface;
import org.pentaho.di.trans.Trans;
import org.pentaho.di.trans.TransHopMeta;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.di.trans.step.RowAdapter;
import org.pentaho.di.trans.step.StepInterface;
import org.pentaho.di.trans.step.StepMeta;
import org.pentaho.di.trans.steps.calculator.CalculatorMeta;
import org.pentaho.di.trans.steps.calculator.CalculatorMetaFunction;
import org.pentaho.di.trans.steps.dummytrans.DummyTransMeta;
import org.pentaho.di.trans.steps.groupby.GroupByMeta;
import org.pentaho.di.trans.steps.sort.SortRowsMeta;
import org.pentaho.di.trans.steps.tableinput.TableInputMeta;

public class PipelineSamples {

  /** One sample: where it goes, its connection, its query, what it groups and sums, and the figures it works out. */
  static final class Sample {
    String file;
    String name;
    String description;
    String connection;
    String database;
    String sql;
    String[] groupBy;
    String[] sums;
    String[][] calcs; // name, function, field A, field B
    String[] sortBy;
    boolean[] descending;
  }

  static List<Sample> samples() {
    List<Sample> out = new ArrayList<>();

    Sample r = new Sample();
    r.file = "public/Retail/Pipelines/Monthly Sales by Channel.ktr";
    r.name = "Monthly Sales by Channel";
    r.description = "Net sales, cost, gross margin and return rate by month and channel, from the order lines.";
    r.connection = "Retail";
    r.database = "retail";
    // the database sums each day and channel (about 3,500 rows, under the 10,000 input rows of a run on the server);
    // the pipeline adds the days up to months
    r.sql = "SELECT d.YEAR_MONTH, l.CHANNEL, SUM(l.LINE_TOTAL) AS LINE_TOTAL, SUM(l.LINE_COST) AS LINE_COST,\n"
      + "  CAST(SUM(l.RETURNED) AS DOUBLE) AS RETURNED, CAST(COUNT(*) AS DOUBLE) AS LINES\n"
      + "FROM ORDER_LINE l JOIN DIM_DATE d ON d.DATE_KEY = l.ORDER_DATE_KEY\n"
      + "GROUP BY d.YEAR_MONTH, d.DATE_KEY, l.CHANNEL\n"
      + "ORDER BY d.YEAR_MONTH, l.CHANNEL";
    r.groupBy = new String[] { "YEAR_MONTH", "CHANNEL" };
    r.sums = new String[] { "LINE_TOTAL", "LINE_COST", "RETURNED", "LINES" };
    r.calcs = new String[][] { { "GROSS_MARGIN", "SUBTRACT", "LINE_TOTAL", "LINE_COST" },
      { "MARGIN_RATE", "DIVIDE", "GROSS_MARGIN", "LINE_TOTAL" }, { "RETURN_RATE", "DIVIDE", "RETURNED", "LINES" } };
    r.sortBy = new String[] { "YEAR_MONTH", "CHANNEL" };
    r.descending = new boolean[] { false, false };
    out.add( r );

    Sample h = new Sample();
    h.file = "public/Meridian Health/Pipelines/Readmissions by Facility.ktr";
    h.name = "Readmissions by Facility";
    h.description = "Inpatient discharges, 30-day readmissions and the readmission rate by facility, highest rate first.";
    h.connection = "Healthcare";
    h.database = "healthcare";
    h.sql = "SELECT f.FACILITY_NAME, f.REGION, CAST(e.IS_READMITTED_30D AS DOUBLE) AS IS_READMITTED_30D,\n"
      + "  CAST(e.LENGTH_OF_STAY AS DOUBLE) AS LENGTH_OF_STAY, 1.0E0 AS DISCHARGES\n"
      + "FROM ENCOUNTER e JOIN FACILITY f ON f.FACILITY_ID = e.FACILITY_ID\n"
      + "WHERE e.ENCOUNTER_TYPE = 'Inpatient'\n"
      + "ORDER BY f.FACILITY_NAME, f.REGION";
    h.groupBy = new String[] { "FACILITY_NAME", "REGION" };
    h.sums = new String[] { "DISCHARGES", "IS_READMITTED_30D", "LENGTH_OF_STAY" };
    h.calcs = new String[][] { { "READMISSION_RATE", "DIVIDE", "IS_READMITTED_30D", "DISCHARGES" },
      { "AVERAGE_STAY", "DIVIDE", "LENGTH_OF_STAY", "DISCHARGES" } };
    h.sortBy = new String[] { "READMISSION_RATE" };
    h.descending = new boolean[] { true };
    out.add( h );

    Sample s = new Sample();
    s.file = "public/Flowboard SaaS/Pipelines/MRR Movements by Month.ktr";
    s.name = "MRR Movements by Month";
    s.description = "New, expansion, contraction, churned and reactivated MRR by month, with the month's net change.";
    s.connection = "SaaS";
    s.database = "saas";
    // the database sums each month and plan (under 300 rows); the pipeline adds the plans up
    s.sql = "SELECT m.YEAR_MONTH, SUM(r.NEW_MRR) AS NEW_MRR, SUM(r.EXPANSION_MRR) AS EXPANSION_MRR,\n"
      + "  SUM(r.CONTRACTION_MRR) AS CONTRACTION_MRR, SUM(r.CHURNED_MRR) AS CHURNED_MRR, SUM(r.REACTIVATION_MRR) AS REACTIVATION_MRR\n"
      + "FROM MRR_MONTHLY r JOIN DIM_MONTH m ON m.MONTH_KEY = r.MONTH_KEY\n"
      + "GROUP BY m.YEAR_MONTH, r.PLAN_ID\n"
      + "ORDER BY m.YEAR_MONTH";
    s.groupBy = new String[] { "YEAR_MONTH" };
    s.sums = new String[] { "NEW_MRR", "EXPANSION_MRR", "CONTRACTION_MRR", "CHURNED_MRR", "REACTIVATION_MRR" };
    s.calcs = new String[][] { { "GROWTH_MRR", "ADD", "NEW_MRR", "EXPANSION_MRR" },
      { "GROWTH_AND_BACK", "ADD", "GROWTH_MRR", "REACTIVATION_MRR" }, { "LOST_MRR", "ADD", "CONTRACTION_MRR", "CHURNED_MRR" },
      { "NET_NEW_MRR", "ADD", "GROWTH_AND_BACK", "LOST_MRR" } };
    s.sortBy = new String[] { "YEAR_MONTH" };
    s.descending = new boolean[] { false };
    out.add( s );
    return out;
  }

  /** {@code testUrl}: null for the file (the connection only named), else a JDBC URL to run it against. */
  static TransMeta build( Sample sm, String testUrl ) throws Exception {
    TransMeta t = new TransMeta();
    t.setName( sm.name );
    t.setDescription( sm.description );
    DatabaseMeta db = new DatabaseMeta( sm.connection, "HYPERSONIC", "Native", "localhost", sm.database, "9001", "pentaho_user", "" );
    if ( testUrl != null ) {
      db.setDatabaseType( "GENERIC" );
      db.getAttributes().put( "CUSTOM_URL", testUrl );
      db.getAttributes().put( "CUSTOM_DRIVER_CLASS", "org.hsqldb.jdbcDriver" );
      db.setUsername( "SA" );
    }
    t.addDatabase( db );

    TableInputMeta in = new TableInputMeta();
    in.setDefault();
    in.setDatabaseMeta( db );
    in.setSQL( sm.sql );
    StepMeta sIn = new StepMeta( "TableInput", "Read " + sm.database, in );
    sIn.setLocation( 80, 100 );

    GroupByMeta gb = new GroupByMeta();
    gb.allocate( sm.groupBy.length, sm.sums.length );
    gb.setGroupField( sm.groupBy.clone() );
    String[] aggs = new String[ sm.sums.length ];
    int[] types = new int[ sm.sums.length ];
    for ( int i = 0; i < sm.sums.length; i++ ) {
      aggs[ i ] = sm.sums[ i ];
      types[ i ] = GroupByMeta.TYPE_GROUP_SUM;
    }
    gb.setAggregateField( aggs );
    gb.setSubjectField( sm.sums.clone() );
    gb.setAggregateType( types );
    gb.setValueField( new String[ sm.sums.length ] );
    gb.setPassAllRows( false );
    gb.setAlwaysGivingBackOneRow( false );
    StepMeta sGb = new StepMeta( "GroupBy", "Totals", gb );
    sGb.setLocation( 280, 100 );

    CalculatorMeta calc = new CalculatorMeta();
    CalculatorMetaFunction[] fs = new CalculatorMetaFunction[ sm.calcs.length ];
    for ( int i = 0; i < sm.calcs.length; i++ ) {
      String[] c = sm.calcs[ i ];
      int type = CalculatorMetaFunction.getCalcFunctionType( c[ 1 ] );
      // rates and averages to four decimals, amounts to two
      int precision = "DIVIDE".equals( c[ 1 ] ) ? 4 : 2;
      fs[ i ] = new CalculatorMetaFunction( c[ 0 ], type, c[ 2 ], c[ 3 ], null, ValueMetaInterface.TYPE_NUMBER, 12, precision, false, "", "", "", "" );
    }
    calc.setCalculation( fs );
    StepMeta sCalc = new StepMeta( "Calculator", "Rates", calc );
    sCalc.setLocation( 480, 100 );

    SortRowsMeta sort = new SortRowsMeta();
    sort.setDefault();
    sort.allocate( sm.sortBy.length );
    sort.setFieldName( sm.sortBy.clone() );
    boolean[] asc = new boolean[ sm.sortBy.length ];
    boolean[] cs = new boolean[ sm.sortBy.length ];
    boolean[] coll = new boolean[ sm.sortBy.length ];
    boolean[] pre = new boolean[ sm.sortBy.length ];
    for ( int i = 0; i < asc.length; i++ ) {
      asc[ i ] = !sm.descending[ i ];
    }
    sort.setAscending( asc );
    sort.setCaseSensitive( cs );
    sort.setCollatorEnabled( coll );
    sort.setPreSortedField( pre );
    StepMeta sSort = new StepMeta( "SortRows", "Sort", sort );
    sSort.setLocation( 680, 100 );

    StepMeta sOut = new StepMeta( "Dummy", sm.name, new DummyTransMeta() );
    sOut.setLocation( 880, 100 );

    for ( StepMeta st : new StepMeta[] { sIn, sGb, sCalc, sSort, sOut } ) {
      st.setDraw( true ); // shown on the canvas (a step not drawn is hidden in the editor)
      t.addStep( st );
    }
    t.addTransHop( new TransHopMeta( sIn, sGb ) );
    t.addTransHop( new TransHopMeta( sGb, sCalc ) );
    t.addTransHop( new TransHopMeta( sCalc, sSort ) );
    t.addTransHop( new TransHopMeta( sSort, sOut ) );
    return t;
  }

  /** The engine's XML without the connection definitions: the steps keep only the connection's name. */
  static String xml( TransMeta t ) throws Exception {
    String x = t.getXML();
    x = x.replaceAll( "(?s)\\s*<connection>\\s*<(connection_id|name)\\b.*?</connection>", "" );
    // the same file on every run: fixed dates instead of the moment it was written
    x = x.replaceAll( "<(created|modified)_date>[^<]*</", "<$1_date>2026/12/24 00:00:00.000</" );
    if ( x.contains( "<server>" ) || x.contains( "<password>" ) ) {
      throw new IllegalStateException( t.getName() + ": a connection definition is left in the file" );
    }
    return x;
  }

  public static void main( String[] args ) throws Exception {
    KettleEnvironment.init( false );
    if ( args.length > 0 && "--run".equals( args[ 0 ] ) ) {
      Map<String, String> urls = new LinkedHashMap<>();
      for ( int i = 1; i < args.length; i++ ) {
        String[] kv = args[ i ].split( "=", 2 );
        urls.put( kv[ 0 ], kv[ 1 ] );
      }
      int failed = 0;
      for ( Sample sm : samples() ) {
        if ( !urls.containsKey( sm.database ) ) {
          continue;
        }
        TransMeta t = build( sm, urls.get( sm.database ) );
        Trans trans = new Trans( t );
        trans.prepareExecution( null );
        List<String> rows = new ArrayList<>();
        StepInterface last = trans.getStepInterface( sm.name, 0 );
        last.addRowListener( new RowAdapter() {
          @Override
          public void rowWrittenEvent( RowMetaInterface meta, Object[] row ) {
            if ( rows.size() < 3 ) {
              StringBuilder b = new StringBuilder();
              for ( int i = 0; i < meta.size(); i++ ) {
                b.append( meta.getValueMeta( i ).getName() ).append( '=' ).append( row[ i ] ).append( "  " );
              }
              rows.add( b.toString() );
            }
          }
        } );
        trans.startThreads();
        trans.waitUntilFinished();
        long written = last.getLinesWritten();
        boolean ok = trans.getErrors() == 0 && written > 0;
        failed += ok ? 0 : 1;
        System.out.println( ( ok ? "OK   " : "FAIL " ) + sm.file + ": " + written + " rows, " + trans.getErrors() + " errors" );
        rows.forEach( x -> System.out.println( "     " + x ) );
      }
      System.exit( failed == 0 ? 0 : 1 );
    }
    File base = new File( args[ 0 ] );
    for ( Sample sm : samples() ) {
      File f = new File( base, sm.file );
      f.getParentFile().mkdirs();
      Files.write( f.toPath(), xml( build( sm, null ) ).getBytes( StandardCharsets.UTF_8 ) );
      System.out.println( "wrote " + sm.file );
    }
  }
}
