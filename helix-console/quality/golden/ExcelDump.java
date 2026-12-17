import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Color;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.hssf.usermodel.HSSFCellStyle;
import org.apache.poi.hssf.usermodel.HSSFFont;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.hssf.util.HSSFColor;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;

/**
 * CWBA-51: what a report's Excel export (xls or xlsx) contains, as stable JSON, for the golden files.
 *
 * Per sheet: merged ranges, column widths, and for every non-empty cell its value (raw and as Excel shows it), number
 * format, font (name, size, bold, italic, underline, colour), fill colour and borders. Uses the Apache POI the server
 * already ships, so nothing is added to the console's dependencies:
 *
 *   java -cp "<server>/tomcat/webapps/pentaho/WEB-INF/lib/*" ExcelDump.java report.xlsx
 */
public class ExcelDump {
  public static void main( String[] args ) throws Exception {
    if ( args.length != 1 ) {
      System.err.println( "usage: ExcelDump <file.xls|file.xlsx>" );
      System.exit( 2 );
    }
    Locale.setDefault( Locale.US );
    try ( Workbook wb = WorkbookFactory.create( new File( args[ 0 ] ), null, true ) ) {
      DataFormatter shown = new DataFormatter( Locale.US );
      StringBuilder out = new StringBuilder( "{\"sheets\":[" );
      for ( int s = 0; s < wb.getNumberOfSheets(); s++ ) {
        Sheet sheet = wb.getSheetAt( s );
        if ( s > 0 ) {
          out.append( ',' );
        }
        out.append( "\n{\"name\":" ).append( q( sheet.getSheetName() ) );
        List<String> merged = new ArrayList<>();
        for ( CellRangeAddress r : sheet.getMergedRegions() ) {
          merged.add( q( r.formatAsString() ) );
        }
        merged.sort( null );
        out.append( ",\"merged\":[" ).append( String.join( ",", merged ) ).append( ']' );
        int lastColumn = 0;
        for ( Row row : sheet ) {
          lastColumn = Math.max( lastColumn, row.getLastCellNum() );
        }
        out.append( ",\"columnWidths\":[" );
        for ( int c = 0; c < lastColumn; c++ ) {
          out.append( c > 0 ? "," : "" ).append( sheet.getColumnWidth( c ) );
        }
        out.append( "],\"cells\":[" );
        boolean first = true;
        for ( Row row : sheet ) {
          for ( Cell cell : row ) {
            if ( cell.getCellType() == CellType.BLANK && cell.getCellStyle().getIndex() == 0 ) {
              continue;
            }
            out.append( first ? "\n" : ",\n" );
            first = false;
            CellStyle st = cell.getCellStyle();
            Font font = wb.getFontAt( st.getFontIndex() );
            out.append( "{\"ref\":" ).append( q( new CellReference( cell ).formatAsString() ) )
              .append( ",\"type\":" ).append( q( cell.getCellType().name() ) )
              .append( ",\"value\":" ).append( q( raw( cell ) ) )
              .append( ",\"shown\":" ).append( q( shown.formatCellValue( cell ) ) )
              .append( ",\"format\":" ).append( q( st.getDataFormatString() ) )
              .append( ",\"font\":{\"name\":" ).append( q( font.getFontName() ) )
              .append( ",\"size\":" ).append( font.getFontHeightInPoints() )
              .append( ",\"bold\":" ).append( font.getBold() )
              .append( ",\"italic\":" ).append( font.getItalic() )
              .append( ",\"underline\":" ).append( font.getUnderline() )
              .append( ",\"color\":" ).append( q( fontColor( wb, font ) ) ).append( '}' )
              .append( ",\"fill\":" ).append( q( fillColor( wb, st ) ) )
              .append( ",\"align\":" ).append( q( st.getAlignment().name() ) )
              .append( ",\"borders\":" ).append( q( st.getBorderTop() + "/" + st.getBorderRight() + "/"
                + st.getBorderBottom() + "/" + st.getBorderLeft() ) )
              .append( '}' );
          }
        }
        out.append( "]}" );
      }
      out.append( "]}\n" );
      System.out.print( out );
    }
  }

  private static String raw( Cell cell ) {
    switch ( cell.getCellType() ) {
      case NUMERIC:
        return Double.toString( cell.getNumericCellValue() );
      case BOOLEAN:
        return Boolean.toString( cell.getBooleanCellValue() );
      case FORMULA:
        return "=" + cell.getCellFormula();
      case STRING:
        return cell.getStringCellValue();
      default:
        return "";
    }
  }

  private static String fontColor( Workbook wb, Font font ) {
    if ( font instanceof XSSFFont ) {
      return hex( ( (XSSFFont) font ).getXSSFColor() );
    }
    if ( font instanceof HSSFFont && wb instanceof HSSFWorkbook ) {
      return hex( ( (HSSFFont) font ).getHSSFColor( (HSSFWorkbook) wb ) );
    }
    return "";
  }

  private static String fillColor( Workbook wb, CellStyle st ) {
    if ( st instanceof XSSFCellStyle ) {
      return hex( ( (XSSFCellStyle) st ).getFillForegroundXSSFColor() );
    }
    if ( st instanceof HSSFCellStyle ) {
      return hex( ( (HSSFCellStyle) st ).getFillForegroundColorColor() );
    }
    return "";
  }

  private static String hex( Color c ) {
    if ( c instanceof XSSFColor ) {
      String h = ( (XSSFColor) c ).getARGBHex();
      return h == null ? "" : h;
    }
    if ( c instanceof HSSFColor ) {
      short[] t = ( (HSSFColor) c ).getTriplet();
      return String.format( "FF%02X%02X%02X", t[ 0 ], t[ 1 ], t[ 2 ] );
    }
    return "";
  }

  private static String q( String s ) {
    if ( s == null ) {
      return "null";
    }
    StringBuilder b = new StringBuilder( "\"" );
    for ( char ch : s.toCharArray() ) {
      switch ( ch ) {
        case '"': b.append( "\\\"" ); break;
        case '\\': b.append( "\\\\" ); break;
        case '\n': b.append( "\\n" ); break;
        case '\r': b.append( "\\r" ); break;
        case '\t': b.append( "\\t" ); break;
        default:
          if ( ch < 0x20 ) {
            b.append( String.format( "\\u%04x", (int) ch ) );
          } else {
            b.append( ch );
          }
      }
    }
    return b.append( '"' ).toString();
  }
}
