package com.ecbed.remote;
import java.util.Locale;
public final class Protocol {
public static final int STOP=0x0001, HEAD_UP=0x0101, HEAD_DOWN=0x0102, FOOT_UP=0x0105, FOOT_DOWN=0x0106, BOTH_UP=0x0110, FLAT=0x0111, SNORE=0x0301, TV=0x0302, ZERO_G=0x0303, M1=0x0311, M2=0x0313;
private Protocol(){}
public static byte[] frame(int sequence,int opcode){if(sequence<0||sequence>255||opcode<0||opcode>65535)throw new IllegalArgumentException();return new byte[]{(byte)sequence,1,(byte)opcode,(byte)(opcode>>>8),0,0,0,0};}
public static int next(int sequence){return (sequence+1)&255;}
public static String hex(byte[] data){StringBuilder b=new StringBuilder();for(byte x:data){if(b.length()>0)b.append(' ');b.append(String.format(Locale.ROOT,"%02X",x&255));}return b.toString();}
}