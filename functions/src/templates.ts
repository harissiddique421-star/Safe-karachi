// Notification text. Generic by design: no names, coordinates or medical
// details, because these strings can appear on a locked screen.
// Urdu and Roman Urdu wording must be reviewed by a native speaker before launch.

export type Lang = 'en' | 'ur' | 'roman_ur';
export type TemplateKey =
  | 'sos_alert' | 'medical_alert' | 'journey_reminder_contacts' | 'journey_reminder_owner'
  | 'resolved' | 'cancelled' | 'contact_responding' | 'donor_contact_request';

type Text = { title: string; body: string };

const TEMPLATES: Record<TemplateKey, Record<Lang, Text>> = {
  sos_alert: {
    en: { title: 'SAFE KARACHI – Emergency Alert', body: 'A trusted contact has activated an emergency SOS. Please check their last known location and contact them immediately.' },
    ur: { title: 'سیف کراچی – ہنگامی الرٹ', body: 'آپ کے ایک قابلِ اعتماد رابطے نے ہنگامی SOS فعال کیا ہے۔ براہِ کرم ان کا آخری معلوم مقام دیکھیں اور فوراً ان سے رابطہ کریں۔' },
    roman_ur: { title: 'SAFE KARACHI – Emergency Alert', body: 'Aap ke ek trusted contact ne emergency SOS activate kiya hai. Baraye meherbani unki aakhri maloom location dekhein aur foran un se rabta karein.' },
  },
  medical_alert: {
    en: { title: 'Medical Assistance Requested', body: 'A trusted contact has requested medical assistance. Open the emergency alert for available details.' },
    ur: { title: 'طبی مدد کی درخواست', body: 'آپ کے ایک قابلِ اعتماد رابطے نے طبی مدد کی درخواست کی ہے۔ دستیاب تفصیلات کے لیے ہنگامی الرٹ کھولیں۔' },
    roman_ur: { title: 'Medical Madad ki Darkhwast', body: 'Aap ke ek trusted contact ne medical madad ki darkhwast ki hai. Tafseelat ke liye emergency alert kholein.' },
  },
  journey_reminder_contacts: {
    en: { title: 'Journey Check-in Reminder', body: 'Your trusted contact has not confirmed arrival. Please contact them to check whether they are safe.' },
    ur: { title: 'سفر چیک اِن یاد دہانی', body: 'آپ کے قابلِ اعتماد رابطے نے پہنچنے کی تصدیق نہیں کی۔ براہِ کرم ان سے رابطہ کر کے خیریت معلوم کریں۔' },
    roman_ur: { title: 'Safar Check-in Reminder', body: 'Aap ke trusted contact ne pohanchne ki tasdeeq nahi ki. Baraye meherbani un se rabta kar ke khairiyat maloom karein.' },
  },
  journey_reminder_owner: {
    en: { title: 'Have you arrived?', body: 'Your expected arrival time has passed. Confirm arrival or extend your journey.' },
    ur: { title: 'کیا آپ پہنچ گئے؟', body: 'آپ کے پہنچنے کا متوقع وقت گزر چکا ہے۔ پہنچنے کی تصدیق کریں یا سفر کا وقت بڑھائیں۔' },
    roman_ur: { title: 'Kya aap pohanch gaye?', body: 'Aap ke pohanchne ka waqt guzar chuka hai. Tasdeeq karein ya safar ka waqt barhayein.' },
  },
  resolved: {
    en: { title: 'Emergency Resolved', body: 'The user has marked their emergency as resolved. Location sharing for this incident has stopped.' },
    ur: { title: 'ہنگامی صورتحال ختم', body: 'صارف نے اپنی ہنگامی صورتحال کو حل شدہ قرار دیا ہے۔ اس واقعے کے لیے مقام کی شیئرنگ بند ہو گئی ہے۔' },
    roman_ur: { title: 'Emergency Khatam', body: 'User ne apni emergency ko resolved mark kar diya hai. Is incident ke liye location sharing band ho gayi hai.' },
  },
  cancelled: {
    en: { title: 'Alert Cancelled', body: 'The user cancelled their alert. It may have been activated by accident. Location sharing has stopped.' },
    ur: { title: 'الرٹ منسوخ', body: 'صارف نے اپنا الرٹ منسوخ کر دیا ہے۔ ممکن ہے یہ غلطی سے فعال ہوا ہو۔ مقام کی شیئرنگ بند ہو گئی ہے۔' },
    roman_ur: { title: 'Alert Cancel', body: 'User ne apna alert cancel kar diya hai. Shayad yeh ghalti se activate hua tha. Location sharing band ho gayi hai.' },
  },
  contact_responding: {
    en: { title: 'Update on emergency alert', body: 'A trusted contact has responded to the alert. Open the app for details.' },
    ur: { title: 'ہنگامی الرٹ پر اپ ڈیٹ', body: 'ایک قابلِ اعتماد رابطے نے الرٹ کا جواب دیا ہے۔ تفصیل کے لیے ایپ کھولیں۔' },
    roman_ur: { title: 'Emergency Alert Update', body: 'Ek trusted contact ne alert ka jawab diya hai. Tafseel ke liye app kholein.' },
  },
  donor_contact_request: {
    en: { title: 'Blood donation request', body: 'Someone has asked to contact you about a verified blood request. Open the app to accept or decline.' },
    ur: { title: 'خون کے عطیے کی درخواست', body: 'کسی نے تصدیق شدہ خون کی درخواست کے بارے میں آپ سے رابطے کی اجازت مانگی ہے۔ قبول یا رد کرنے کے لیے ایپ کھولیں۔' },
    roman_ur: { title: 'Khoon ke Atiye ki Darkhwast', body: 'Kisi ne verified blood request ke baare mein aap se rabte ki ijazat maangi hai. Accept ya decline karne ke liye app kholein.' },
  },
};

export function template(key: TemplateKey, lang: string | undefined): Text {
  const l: Lang = lang === 'ur' || lang === 'roman_ur' ? lang : 'en';
  return TEMPLATES[key][l];
}
