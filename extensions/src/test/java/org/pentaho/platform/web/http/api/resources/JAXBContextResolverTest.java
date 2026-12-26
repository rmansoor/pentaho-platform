/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.api.resources;

import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.Marshaller;
import jakarta.xml.bind.annotation.XmlAccessType;
import jakarta.xml.bind.annotation.XmlAccessorType;
import jakarta.xml.bind.annotation.XmlAttribute;
import jakarta.xml.bind.annotation.XmlElement;
import jakarta.xml.bind.annotation.XmlElementWrapper;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlValue;
import org.glassfish.jersey.jettison.JettisonJaxbContext;
import org.glassfish.jersey.jettison.JettisonMarshaller;
import org.glassfish.jersey.jettison.JettisonUnmarshaller;
import org.junit.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * The expected JSON strings were produced by the 10.1 resolver code (Jersey 1.19.1 {@code JSONJAXBContext}, mapped
 * notation with root unwrapping) run on the same beans, so they are what 10.1 sent on the wire.
 */
public class JAXBContextResolverTest {

  @XmlRootElement
  @XmlAccessorType( XmlAccessType.FIELD )
  public static class Bean {
    String name;
    int count;
    boolean flag;
    double ratio;
    Long big;
    ArrayList<String> tags;
    List<Setting> items;
    Setting one;
    String empty;
  }

  @XmlRootElement
  @XmlAccessorType( XmlAccessType.FIELD )
  public static class Attr {
    @XmlAttribute
    String id;
    @XmlAttribute
    Integer n;
    @XmlValue
    String text;
  }

  @XmlRootElement
  @XmlAccessorType( XmlAccessType.FIELD )
  public static class Holder {
    Attr attr;
    @XmlElement( name = "entry" )
    List<Setting> entries;
    @XmlElementWrapper( name = "wrap" )
    @XmlElement( name = "w" )
    List<String> wrapped;
    Setting none;
  }

  @XmlRootElement
  @XmlAccessorType( XmlAccessType.FIELD )
  public static class Typed {
    @XmlAttribute
    String type;
    String v;
  }

  /** JAXB cannot build a context for this: it has no no-arg constructor. */
  @XmlRootElement
  @XmlAccessorType( XmlAccessType.FIELD )
  public static class Broken {
    String a;

    public Broken( String a ) {
      this.a = a;
    }
  }

  private static Bean bean() {
    Bean b = new Bean();
    b.name = "n";
    b.count = 5;
    b.flag = true;
    b.ratio = 1.5;
    b.big = 7L;
    b.tags = new ArrayList<String>( Arrays.asList( "x" ) );
    b.items = Arrays.asList( new Setting( "a", "b" ) );
    b.one = new Setting( "o", null );
    b.empty = "";
    return b;
  }

  private static String json( JAXBContext context, Object o ) throws Exception {
    StringWriter writer = new StringWriter();
    JettisonMarshaller marshaller = JettisonJaxbContext.getJSONMarshaller( context.createMarshaller() );
    marshaller.marshallToJSON( o, writer );
    return writer.toString();
  }

  private static <T> T read( JAXBContext context, String json, Class<T> type ) throws Exception {
    JettisonUnmarshaller unmarshaller = JettisonJaxbContext.getJSONUnmarshaller( context.createUnmarshaller() );
    return unmarshaller.unmarshalFromJSON( new StringReader( json ), type );
  }

  private static String xml( JAXBContext context, Object o ) throws Exception {
    StringWriter writer = new StringWriter();
    Marshaller marshaller = context.createMarshaller();
    marshaller.marshal( o, writer );
    return writer.toString();
  }

  // 1. a JaxbList of 1 item and of 0 items
  @Test
  public void jaxbListOfOneAndOfNoItems() throws Exception {
    JAXBContext context = new JAXBContextResolver().getContext( JaxbList.class );
    assertEquals( "{\"Item\":{\"@type\":\"setting\",\"name\":\"a\",\"value\":\"b\"}}",
      json( context, new JaxbList<Setting>( Arrays.asList( new Setting( "a", "b" ) ) ) ) );
    assertEquals( "{}", json( context, new JaxbList<Setting>( new ArrayList<Setting>() ) ) );
    assertEquals( "{\"Item\":{\"@type\":\"xs:string\",\"$\":\"x\"}}",
      json( context, new JaxbList<String>( Arrays.asList( "x" ) ) ) );
  }

  // 2. a Setting and a list of them
  @Test
  public void settingAndListOfSettings() throws Exception {
    JAXBContextResolver resolver = new JAXBContextResolver();
    JAXBContext context = resolver.getContext( Setting.class );
    assertEquals( "{\"name\":\"a\",\"value\":\"b\"}", json( context, new Setting( "a", "b" ) ) );
    assertEquals( "{\"name\":\"a\"}", json( context, new Setting( "a", null ) ) );
    assertEquals( "{\"Item\":[{\"@type\":\"setting\",\"name\":\"a\",\"value\":\"b\"},{\"@type\":\"setting\",\"name\":\"c\"}]}",
      json( resolver.getContext( JaxbList.class ),
        new JaxbList<Setting>( Arrays.asList( new Setting( "a", "b" ), new Setting( "c", null ) ) ) ) );
  }

  @Test
  public void stringsAreEscapedAsBefore() throws Exception {
    JAXBContext context = new JAXBContextResolver().getContext( Setting.class );
    assertEquals( "{\"name\":\"q\\\"b\\\\s/l\\n\\r\\t\\b\\f\\u0001\u00e9<&>\",\"value\":\"\"}",
      json( context, new Setting( "q\"b\\s/l\n\r\t\b\f\u0001\u00e9<&>", "" ) ) );
  }

  // 3, 4 and 5. a bean served on demand: its list fields are arrays, there is no root name, numbers and booleans
  // are strings
  @Test
  public void beanServedOnDemand() throws Exception {
    JAXBContextResolver resolver = new JAXBContextResolver();
    JAXBContext context = resolver.getContext( Bean.class );
    assertNotNull( context );
    assertSame( context, resolver.getContext( Bean.class ) );
    String json = json( context, bean() );
    assertEquals( "{\"name\":\"n\",\"count\":\"5\",\"flag\":\"true\",\"ratio\":\"1.5\",\"big\":\"7\",\"tags\":[\"x\"],"
      + "\"items\":[{\"name\":\"a\",\"value\":\"b\"}],\"one\":{\"name\":\"o\"},\"empty\":\"\"}", json );
    assertFalse( json.contains( "\"bean\"" ) );

    Bean empty = new Bean();
    empty.tags = new ArrayList<String>();
    empty.items = Arrays.asList( new Setting(), new Setting() );
    assertEquals( "{\"count\":\"0\",\"flag\":\"false\",\"ratio\":\"0.0\",\"items\":[{},{}]}", json( context, empty ) );
  }

  @Test
  public void attributesTextRepeatedAndEmptyElements() throws Exception {
    JAXBContextResolver resolver = new JAXBContextResolver();
    JAXBContext context = resolver.getContext( Holder.class );
    Holder h = new Holder();
    Attr attr = new Attr();
    attr.id = "i";
    attr.n = 3;
    attr.text = "t";
    h.attr = attr;
    h.entries = Arrays.asList( new Setting( "k", "v" ) );
    h.wrapped = Arrays.asList( "w1" );
    h.none = new Setting();
    assertEquals( "{\"attr\":{\"@id\":\"i\",\"@n\":\"3\",\"$\":\"t\"},\"entry\":{\"name\":\"k\",\"value\":\"v\"},"
      + "\"wrap\":{\"w\":\"w1\"},\"none\":null}", json( context, h ) );

    Holder h2 = new Holder();
    Attr attr2 = new Attr();
    attr2.id = "j";
    h2.attr = attr2;
    h2.entries = Arrays.asList( new Setting( "k", "v" ), new Setting() );
    h2.wrapped = new ArrayList<String>();
    assertEquals( "{\"attr\":{\"@id\":\"j\"},\"entry\":[{\"name\":\"k\",\"value\":\"v\"},null],\"wrap\":null}",
      json( context, h2 ) );
  }

  // 6. round trip
  @Test
  public void roundTrip() throws Exception {
    JAXBContextResolver resolver = new JAXBContextResolver();
    JAXBContext context = resolver.getContext( Bean.class );
    Bean original = bean();
    Bean back = read( context, json( context, original ), Bean.class );
    assertEquals( original.name, back.name );
    assertEquals( original.count, back.count );
    assertEquals( original.flag, back.flag );
    assertEquals( original.ratio, back.ratio, 0 );
    assertEquals( original.big, back.big );
    assertEquals( original.tags, back.tags );
    assertEquals( 1, back.items.size() );
    assertEquals( "a", back.items.get( 0 ).getName() );
    assertEquals( "b", back.items.get( 0 ).getValue() );
    assertEquals( "o", back.one.getName() );
    assertNull( back.one.getValue() );
    assertEquals( "", back.empty );
    assertEquals( json( context, original ), json( context, back ) );

    JAXBContext listContext = resolver.getContext( JaxbList.class );
    JaxbList<Setting> list = new JaxbList<Setting>( Arrays.asList( new Setting( "a", "b" ), new Setting( "c", "d" ) ) );
    JaxbList<?> listBack = read( listContext, json( listContext, list ), JaxbList.class );
    assertEquals( 2, listBack.getList().size() );
    assertEquals( "c", ( (Setting) listBack.getList().get( 1 ) ).getName() );
    JaxbList<?> oneBack = read( listContext, "{\"Item\":{\"@type\":\"setting\",\"name\":\"a\",\"value\":\"b\"}}",
      JaxbList.class );
    assertEquals( "a", ( (Setting) oneBack.getList().get( 0 ) ).getName() );
  }

  @Test
  public void readsWhatOlderClientsSend() throws Exception {
    JAXBContext context = new JAXBContextResolver().getContext( Bean.class );
    // JSON numbers and booleans, a single object where an array is expected, a single value for an array field
    Bean b = read( context, "{\"name\":\"n\",\"count\":5,\"flag\":true,\"ratio\":\"1.5\",\"tags\":\"z\","
      + "\"items\":{\"name\":\"a\"},\"one\":null,\"unknown\":{\"z\":\"1\"}}", Bean.class );
    assertEquals( "n", b.name );
    assertEquals( 5, b.count );
    assertTrue( b.flag );
    assertEquals( 1.5, b.ratio, 0 );
    assertEquals( Collections.singletonList( "z" ), b.tags );
    assertEquals( "a", b.items.get( 0 ).getName() );
    assertNull( b.one );
    Setting s = read( context, "{\"name\":\"\\u00e9\\n\\/x\"}", Setting.class );
    assertEquals( "\u00e9\n/x", s.getName() );
    Attr attr = read( new JAXBContextResolver().getContext( Attr.class ), "{\"@id\":\"i\",\"@n\":\"4\",\"$\":\"t\"}",
      Attr.class );
    assertEquals( "i", attr.id );
    assertEquals( Integer.valueOf( 4 ), attr.n );
    assertEquals( "t", attr.text );
  }

  @Test
  public void aPlainTypeAttributeIsReadBack() throws Exception {
    JAXBContextResolver resolver = new JAXBContextResolver();
    JAXBContext context = resolver.getContext( Typed.class );
    Typed t = new Typed();
    t.type = "t";
    t.v = "w";
    assertEquals( "{\"@type\":\"t\",\"v\":\"w\"}", json( context, t ) );
    Typed back = read( context, "{\"@type\":\"t\",\"v\":\"w\"}", Typed.class );
    assertEquals( "t", back.type );
    assertEquals( "w", back.v );
  }

  // XML is unchanged
  @Test
  public void xmlIsPlainJaxb() throws Exception {
    JAXBContextResolver resolver = new JAXBContextResolver();
    assertEquals( xml( JAXBContext.newInstance( Bean.class ), bean() ), xml( resolver.getContext( Bean.class ), bean() ) );
    JaxbList<Setting> list = new JaxbList<Setting>( Arrays.asList( new Setting( "a", "b" ) ) );
    assertEquals( xml( JAXBContext.newInstance( ArrayList.class, JaxbList.class, Setting.class ), list ),
      xml( resolver.getContext( JaxbList.class ), list ) );
    Setting back = (Setting) resolver.getContext( Setting.class ).createUnmarshaller()
      .unmarshal( new StringReader( "<setting><name>a</name><value>b</value></setting>" ) );
    assertEquals( "b", back.getValue() );
  }

  @Test
  public void alwaysServesItsBaseTypes() throws Exception {
    JAXBContextResolver resolver = new JAXBContextResolver();
    JAXBContext context = resolver.getContext( JaxbList.class );
    assertSame( context, resolver.getContext( Setting.class ) );
    assertSame( context, resolver.getContext( ArrayList.class ) );
  }

  @Test
  public void aTypeJaxbCannotHandleGivesNull() throws Exception {
    JAXBContextResolver resolver = new JAXBContextResolver();
    assertNull( resolver.getContext( Broken.class ) );
    // the resolver keeps working for other types
    assertEquals( "{\"name\":\"a\",\"value\":\"b\"}", json( resolver.getContext( Setting.class ), new Setting( "a", "b" ) ) );
    assertNotNull( resolver.getContext( Bean.class ) );
  }

  @Test
  public void isThreadSafe() throws Exception {
    final JAXBContextResolver resolver = new JAXBContextResolver();
    final Class<?>[] classes = { Bean.class, Attr.class, Holder.class, Setting.class, JaxbList.class };
    ExecutorService pool = Executors.newFixedThreadPool( 8 );
    try {
      List<Future<String>> results = new ArrayList<Future<String>>();
      for ( int i = 0; i < 40; i++ ) {
        final Class<?> type = classes[ i % classes.length ];
        results.add( pool.submit( new Callable<String>() {
          public String call() throws Exception {
            JAXBContext context = resolver.getContext( type );
            assertNotNull( context );
            return json( resolver.getContext( Bean.class ), bean() );
          }
        } ) );
      }
      for ( Future<String> result : results ) {
        assertTrue( result.get().contains( "\"items\":[{" ) );
      }
    } finally {
      pool.shutdownNow();
    }
  }
}
